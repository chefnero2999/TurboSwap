import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';

/// One PIN gate, two scopes.
///
/// `vault` puts it in front of private files. `app` puts the same PIN in front of the whole
/// app. Same PIN, same fingerprint shortcut, one place to change it — a second lock is how
/// people end up shut out of their own app.
///
/// Three rules this widget exists to hold:
///  * The PIN always works. Fingerprint is a shortcut, never the only door.
///  * A wrong PIN costs time, never access. There is no state where the correct PIN is
///    refused; the delay ladder in Kotlin enforces that and this screen just reports it.
///  * The recovery path is deliberate and slow: a 10-second hold, a typed word, and it takes
///    the Vault and settings while leaving downloaded models alone.
class AppLockGate extends StatefulWidget {
  final AppSettingsModel settings;
  final Widget child;

  const AppLockGate({
    super.key,
    required this.settings,
    required this.child,
  });

  @override
  State<AppLockGate> createState() => _AppLockGateState();
}

class _AppLockGateState extends State<AppLockGate> {
  final _pinCtrl = TextEditingController();
  bool _unlocked = false;
  bool _busy = false;
  String? _error;
  Timer? _cooldown;
  int _waitSeconds = 0;
  bool _biometricOffered = false;

  @override
  void initState() {
    super.initState();
    _maybePromptBiometric();
  }

  @override
  void dispose() {
    _cooldown?.cancel();
    _pinCtrl.dispose();
    super.dispose();
  }

  bool get _gated =>
      widget.settings.vaultPinSet && widget.settings.lockScope == 'app';

  Future<void> _maybePromptBiometric() async {
    if (!_gated || !widget.settings.vaultBiometricLock) return;
    if (!await EngineBridge.isBiometricAvailable()) return;
    if (!mounted) return;
    setState(() => _biometricOffered = true);
    final ok = await EngineBridge.authenticateBiometric();
    if (!mounted) return;
    if (ok) setState(() => _unlocked = true);
  }

  void _startCooldown(int seconds) {
    _cooldown?.cancel();
    setState(() => _waitSeconds = seconds);
    _cooldown = Timer.periodic(const Duration(seconds: 1), (t) {
      if (!mounted) {
        t.cancel();
        return;
      }
      if (_waitSeconds <= 1) {
        t.cancel();
        setState(() {
          _waitSeconds = 0;
          _error = null;
        });
      } else {
        setState(() => _waitSeconds -= 1);
      }
    });
  }

  Future<void> _submit() async {
    final pin = _pinCtrl.text.trim();
    if (pin.isEmpty || _busy || _waitSeconds > 0) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    final r = await EngineBridge.verifyVaultPin(pin);
    if (!mounted) return;
    setState(() => _busy = false);
    if (r.ok) {
      _pinCtrl.clear();
      setState(() => _unlocked = true);
      return;
    }
    if (r.waitSeconds > 0) {
      _startCooldown(r.waitSeconds);
      setState(() => _error = 'Too many tries. Try again in ${r.waitSeconds}s.');
      return;
    }
    setState(() {
      _error = r.attemptsLeft > 0
          ? 'Wrong PIN. ${r.attemptsLeft} ${r.attemptsLeft == 1 ? 'try' : 'tries'} before a short wait.'
          : 'Wrong PIN.';
    });
  }

  Future<void> _recover() async {
    final typed = await showDialog<String>(
      context: context,
      builder: (ctx) {
        final ctrl = TextEditingController();
        return AlertDialog(
          title: const Text('Forgot your PIN?'),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'This deletes your Vault files and resets settings. '
                'Downloaded models stay, so there is nothing to re-download.',
                style: TextStyle(fontSize: 13.5, height: 1.4),
              ),
              const SizedBox(height: 12),
              TextField(
                controller: ctrl,
                decoration: const InputDecoration(
                  labelText: 'Type RESET to confirm',
                  border: OutlineInputBorder(),
                ),
              ),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx),
              child: const Text('Cancel'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, ctrl.text.trim()),
              child: const Text('Continue'),
            ),
          ],
        );
      },
    );
    if (typed == null || typed.toUpperCase() != 'RESET') return;
    if (!mounted) return;

    // Ten seconds of holding a button. Long enough that nobody does it by accident, and
    // long enough that a passer-by holding your unlocked phone has to mean it.
    final holding = ValueNotifier<double>(0);
    var confirmed = false;
    await showDialog<void>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => AlertDialog(
        title: const Text('Hold to erase'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Text(
              'Hold the button for 10 seconds. The Vault and settings are erased.',
              style: TextStyle(fontSize: 13.5, height: 1.4),
            ),
            const SizedBox(height: 16),
            ValueListenableBuilder<double>(
              valueListenable: holding,
              builder: (_, v, __) => Column(
                children: [
                  LinearProgressIndicator(value: v),
                  const SizedBox(height: 8),
                  Text('${(v * 10).ceil()}s'),
                ],
              ),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Cancel'),
          ),
          Listener(
            onPointerDown: (_) async {
              holding.value = 0;
              for (var i = 1; i <= 100; i++) {
                await Future<void>.delayed(const Duration(milliseconds: 100));
                if (!ctx.mounted) return;
                holding.value = i / 100;
              }
              confirmed = true;
              if (ctx.mounted) Navigator.pop(ctx);
            },
            child: FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: Theme.of(ctx).colorScheme.error,
              ),
              onPressed: () {},
              child: const Text('Hold 10s to erase'),
            ),
          ),
        ],
      ),
    );
    holding.dispose();
    if (!confirmed || !mounted) return;

    final r = await EngineBridge.wipeSettingsAndVault();
    if (!mounted) return;
    if (r['ok'] == true) {
      setState(() {
        _unlocked = true;
        _error = 'Reset done. Set a new PIN in Settings.';
      });
    } else {
      setState(() => _error = r['error']?.toString() ?? 'Reset failed');
    }
  }

  @override
  Widget build(BuildContext context) {
    if (!_gated || _unlocked) return widget.child;

    final cs = Theme.of(context).colorScheme;
    final blocked = _waitSeconds > 0;

    return Scaffold(
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 360),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Icon(Icons.lock_rounded, size: 44, color: cs.primary),
                  const SizedBox(height: 14),
                  const Text(
                    'TurboSwap is locked',
                    textAlign: TextAlign.center,
                    style: TextStyle(fontSize: 19, fontWeight: FontWeight.w800),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    'Enter your PIN. Your fingerprint is a shortcut, not a replacement.',
                    textAlign: TextAlign.center,
                    style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant),
                  ),
                  const SizedBox(height: 20),
                  TextField(
                    controller: _pinCtrl,
                    obscureText: true,
                    enabled: !blocked && !_busy,
                    keyboardType: TextInputType.number,
                    textInputAction: TextInputAction.done,
                    onSubmitted: (_) => _submit(),
                    decoration: InputDecoration(
                      labelText: 'PIN',
                      border: const OutlineInputBorder(),
                      errorText: _error,
                    ),
                  ),
                  const SizedBox(height: 14),
                  FilledButton(
                    onPressed: blocked || _busy ? null : _submit,
                    child: Text(
                      blocked ? 'Wait $_waitSeconds s' : (_busy ? 'Checking…' : 'Unlock'),
                    ),
                  ),
                  if (_biometricOffered) ...[
                    const SizedBox(height: 8),
                    OutlinedButton.icon(
                      onPressed: blocked || _busy
                          ? null
                          : () async {
                              final ok = await EngineBridge.authenticateBiometric();
                              if (!mounted) return;
                              if (ok) setState(() => _unlocked = true);
                            },
                      icon: const Icon(Icons.fingerprint_rounded),
                      label: const Text('Use fingerprint'),
                    ),
                  ],
                  const SizedBox(height: 18),
                  TextButton(
                    onPressed: _busy ? null : _recover,
                    child: const Text('Forgot PIN?'),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
