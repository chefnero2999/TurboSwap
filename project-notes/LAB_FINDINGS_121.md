# Lab self-test, build 121 — what the numbers mean, and one real bug in the report

Owner ran **Lab → self-test** on 1.1.0.40 / build 121 before rendering. Three screenshots.
Verdict: **the measurement is valid and settles the provider question; one line of its summary is
inverted because two timers are never assigned.**

## The numbers (owner's device, Poco X5 Pro / 778G)

Per swap patch, self-test face, **2 threads** (the benchmark pins `lastThreadCount = 2` on purpose,
`NeuralFaceEngine.kt:396-397`, so the tiers are compared on provider and not thread count):

| tier | swap patch | provider trace |
|---|---|---|
| CPU / NEON | 2,461.9 ms | 370 nodes, 2,428–2,468 ms (100% CPU), slowest node Conv 186–189 ms |
| XNNPACK | 2,447.2 ms | 368 nodes CPU (100%) + **12 nodes 2 ms (<1%)** on XNNPACK |
| NNAPI | 2,430.9 ms | 370 nodes, 100% CPU — the accelerator never ran |

Session open: neon 339 ms · xnnpack 215 ms · nnapi 119 ms.

**Conclusions that are supported by this data:**
1. **The model is the entire cost.** 2,419–2,490 ms of node time on CPU, and the single slowest
   node is a Conv at ~187 ms. This matches the render report's 2,699 ms per patch — the Lab number
   is the same cost the Video tab pays on every neural refresh, not a synthetic artefact.
2. **Provider choice is a dead end on this phone.** XNNPACK and NNAPI are within noise of CPU
   (Δ −0.6% / −1.3% against 2,462 ms, well inside the ±5% band the code itself uses). XNNPACK only
   got a 12-node tail; NNAPI ran nothing. There is no speed to win by switching tier.
   **Scope:** this is the legacy Video-tab engine (hififace_256 via `NeuralFaceEngine`). V2's own
   model is a different, much smaller graph and `V2TensorRuntime` has no provider at all, so this
   does NOT answer the V2 accelerator question — it only closes it for the Video tab.
3. **The Drift card is right**: `acceleratorMode`, `powerProfile`, `onnxThreads vs xnnpackThreads`
   all do nothing or are derived. Confirmed independently by the trace.

## The bug: "the model is not the bottleneck" is inverted

That line comes from `NeuralFaceEngine.summarizeBenchmark`, ~line 843:

```kotlin
if (run >= 0 && run / total < 0.5) parts.add("the model is not the bottleneck")
```

`run` is the `runMs` stage timer. In **`runSwapPatch`** (the function the self-test calls, line
1696) the four stage variables are declared at 1736-1739 and **never assigned for the hififace
branch** — `runMs` is only set in the `hyperswap_1a` (~1767) and `simswap_256` (~1800) branches.
hififace is the `else ->` branch (~1814-1836) and has no timers at all. The default swapper is
hififace, so for every real run:

- `warpMs = 0.0`, `prepMs = 0.0`, `readMs = 0.0`, `runMs = 0.0` (never assigned)
- `swapTotal` is the only real number → 2,419 ms
- `summarizeBenchmark` computes `0 / 2419 = 0 < 0.5` → prints **"the model is not the bottleneck"**

It is the exact opposite: the model is ~100% of the cost, as the profiler's own 370-node / 2,428 ms
trace on the same screen proves. The sentence is an artefact of a zero that was never written, not
a finding. Also `lastStages` in `runSwapPatch` (line 1845) omits `prep` and `read` entirely, while
the sibling map in `runSwapPatchWithRawEmbedding` (line 1674) has all four — so the two stage
maps disagree.

**Fix for the next build (small, no behaviour change):**
1. Time the hififace branch in `runSwapPatch` the way `hyperswap_1a` does: wrap
   `nativeWarpAlignedFace` for `warpMs`, `hifi.run(...)` for `runMs`, the two `readTensorToDirectBuffer`
   calls for `readMs`, and carry `prep` as the tensor-build cost.
2. Do not print a conclusion from incomplete data: if `runMs <= 0 && total > 0`, say
   "stage split unavailable for this swapper" instead of judging it.
3. Make the two `lastStages` maps carry the same keys so the self-test and the render path agree.

**Why it matters beyond the wording:** this is the line a reader trusts to decide where to spend
effort. It says "not the model" while the model is 100% of it — that is how a wrong conclusion gets
baked into a build plan.

## Still unmeasured, and worth a Lab run rather than a render

- The benchmark pins **2 threads**; the Video tab renders at **4**. Nothing has swept the thread
  count on this device. A 2/4/6-thread table at one provider would cost one self-test, not a
  render. This is the last cheap speed lever that is not a model change.
- Node-level data already says a Conv is ~187 ms and there are several. A per-node table for the
  hififace graph is the honest way to see whether the cost is depth or a few fat nodes.
