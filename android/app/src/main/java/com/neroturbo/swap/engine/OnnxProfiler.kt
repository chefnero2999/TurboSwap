package com.neroturbo.swap.engine

import org.json.JSONObject

/**
 * Reads an ONNX Runtime profiling trace and answers one question: which execution provider
 * actually ran the work.
 *
 * This exists because four builds were spent inferring provider behaviour from total times,
 * and every inference was wrong. ORT already records the answer per node; the trace is the
 * difference between guessing and knowing.
 *
 * The trace is a JSON array of events. Node executions carry "cat":"Node" with a provider
 * name in "args", plus a duration in "dur" (microseconds). Everything else - session
 * creation, graph optimisation - is separated out because those are one-off costs that a
 * per-frame measurement should not be blamed for.
 */
internal object OnnxProfiler {

    data class ProviderShare(
        val provider: String,
        val nodes: Int,
        val totalMs: Double,
        val share: Double          // fraction of node time, 0..1
    )

    data class SlowestNode(
        val name: String,
        val opName: String,
        val provider: String,
        val ms: Double
    )

    data class Result(
        val ok: Boolean,
        val totalNodeMs: Double,
        val totalSetupMs: Double,
        val nodeCount: Int,
        val providers: List<ProviderShare>,
        val slowest: List<SlowestNode>,
        val dominantProvider: String,
        val error: String? = null,
        /** Node time per model slot, e.g. swapper 900 ms / masker 120 ms. */
        val byModel: List<ModelShare> = emptyList()
    )

    /** One model's slice of the trace. Slots arrive tagged by the engine at merge time. */
    data class ModelShare(
        val slot: String,
        val nodes: Int,
        val totalMs: Double,
        val share: Double
    )

    /** Provider name in the trace carries a version suffix, e.g. "CPUExecutionProvider". */
    private fun normalise(raw: String): String = when {
        // The HTP backend reports itself as e.g. "INFP-8bit" / "INFP-16bit" rather than
        // naming QNN. Passed through raw, that looked like an unknown provider and hid the
        // one case where an accelerator was measurably doing work.
        raw.contains("INFP", true) || raw.contains("HTP", true) -> "QNN-HTP"
        raw.contains("Nnapi", true) -> "NNAPI"
        raw.contains("Xnnpack", true) -> "XNNPACK"
        raw.contains("CPU", true) -> "CPU"
        raw.contains("Qnn", true) -> "QNN"
        else -> raw
    }

    fun parse(traceJson: String): Result = try {
        val root = org.json.JSONArray(traceJson)
        val nodeMs = mutableMapOf<String, Double>()
        val nodeCount = mutableMapOf<String, Int>()
        val modelMs = mutableMapOf<String, Double>()
        val modelCount = mutableMapOf<String, Int>()
        val slowest = mutableListOf<SlowestNode>()
        var setupUs = 0.0

        for (i in 0 until root.length()) {
            val e = root.optJSONObject(i) ?: continue
            val cat = e.optString("cat", "")
            val durUs = e.optDouble("dur", 0.0)
            if (cat == "Node") {
                val args = e.optJSONObject("args")
                val providerRaw = args?.optString("provider", "")?.takeIf { it.isNotBlank() }
                    ?: args?.optString("execution_provider", "")?.takeIf { it.isNotBlank() }
                    ?: "unknown"
                val provider = normalise(providerRaw)
                nodeMs[provider] = (nodeMs[provider] ?: 0.0) + durUs / 1000.0
                nodeCount[provider] = (nodeCount[provider] ?: 0) + 1
                // The engine tags each event with the model slot when it merges traces.
                // Untagged events stay under "unknown" rather than being quietly dropped.
                val slot = args?.optString("nr_slot", "")?.takeIf { it.isNotBlank() } ?: "unknown"
                modelMs[slot] = (modelMs[slot] ?: 0.0) + durUs / 1000.0
                modelCount[slot] = (modelCount[slot] ?: 0) + 1
                slowest.add(
                    SlowestNode(
                        name = e.optString("name", "?"),
                        opName = (args?.optString("op_name", "") ?: "").ifBlank {
                            e.optString("name", "?").substringAfterLast('_')
                        },
                        provider = provider,
                        ms = durUs / 1000.0
                    )
                )
            } else if (cat == "Session" || cat.contains("Optimiz", true)) {
                setupUs += durUs
            }
        }

        val totalMs = nodeMs.values.sum()
        val providers = nodeMs.entries
            .sortedByDescending { it.value }
            .map { (p, ms) ->
                ProviderShare(
                    provider = p,
                    nodes = nodeCount[p] ?: 0,
                    totalMs = ms,
                    share = if (totalMs > 0) ms / totalMs else 0.0
                )
            }
        val byModel = modelMs.entries
            .sortedByDescending { it.value }
            .map { (slot, ms) ->
                ModelShare(
                    slot = slot,
                    nodes = modelCount[slot] ?: 0,
                    totalMs = ms,
                    share = if (totalMs > 0) ms / totalMs else 0.0
                )
            }
        Result(
            ok = totalMs > 0,
            totalNodeMs = totalMs,
            totalSetupMs = setupUs / 1000.0,
            nodeCount = nodeCount.values.sum(),
            providers = providers,
            slowest = slowest.sortedByDescending { it.ms }.take(5),
            dominantProvider = providers.firstOrNull()?.provider ?: "none",
            error = if (totalMs > 0) null else "No node events in the trace.",
            byModel = byModel
        )
    } catch (t: Throwable) {
        Result(
            false, 0.0, 0.0, 0, emptyList(), emptyList(), "none",
            t.message ?: "Unreadable trace.", emptyList()
        )
    }

    /**
     * Formats a share so a provider that did real work never prints as nothing.
     *
     * "CPU 736 nodes 4888 ms (100%)" beside "XNNPACK 24 nodes 4 ms (0%)" reads as a single
     * provider having run everything. XNNPACK did run 24 nodes; rounding to whole percents
     * hid that. Anything under a percent now says "<1%".
     */
    private fun pct(fraction: Double): String = when {
        fraction <= 0.0 -> "0%"
        fraction < 0.01 -> "<1%"
        else -> "${"%.0f".format(fraction * 100)}%"
    }

    /** One-line summary for the lab log. States the conclusion, not the raw numbers. */
    fun summarise(r: Result): String {
        if (!r.ok) return "Profiler produced no node data: ${r.error}"
        val parts = r.providers.joinToString(" · ") {
            "${it.provider} ${it.nodes} nodes ${"%.0f".format(it.totalMs)} ms (${pct(it.share)})"
        }
        val verdict = when {
            r.providers.size == 1 && r.dominantProvider == "CPU" ->
                "every node ran on CPU — the accelerator never got any work"
            r.providers.size == 1 ->
                "every node ran on ${r.dominantProvider}"
            else ->
                "split across ${r.providers.size} providers, ${r.dominantProvider} dominant"
        }
        val top = r.slowest.firstOrNull()
        val slow = top?.let {
            "; slowest node ${it.opName} ${"%.0f".format(it.ms)} ms on ${it.provider}"
        } ?: ""
        // Which model the time belonged to. Without this the trace says a Conv was slow but
        // not whether it was the swapper or the masker, which is not actionable.
        val models = if (r.byModel.size > 1) {
            val split = r.byModel.joinToString(", ") {
                "${it.slot} ${"%.0f".format(it.totalMs)} ms (${pct(it.share)}, ${it.nodes} nodes)"
            }
            "; by model: $split"
        } else ""
        return "$parts; $verdict$slow$models"
    }

    /**
     * Trailing summary used by the Lab card, which needs the model split on its own line
     * rather than buried at the end of a sentence.
     */
    fun modelSplit(r: Result): String? =
        if (r.ok && r.byModel.size > 1) {
            r.byModel.joinToString(" · ") {
                "${it.slot} ${"%.0f".format(it.totalMs)} ms (${pct(it.share)})"
            }
        } else {
            null
        }
}
