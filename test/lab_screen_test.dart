import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/lab_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.neroturbo.swap/engine');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  void mock(Future<dynamic> Function(MethodCall call) f) {
    messenger.setMockMethodCallHandler(channel, f);
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
  }

  Future<void> pumpLab(WidgetTester t) async {
    // Tall enough that the whole tool list builds: the Lab tab now has six tools, and a
    // lazily-built ListView that never reaches the Housekeeping section cannot be tapped.
    t.view.physicalSize = const Size(400, 2600);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    await t.pumpWidget(
      MaterialApp(
        home: LabScreen(
          settings: const AppSettingsModel(),
          onUpdateSettings: (_) async {},
          onRefreshModels: () async {},
        ),
      ),
    );
    await t.pumpAndSettle();
  }

  testWidgets('lab renders its tools and says it is experimental', (t) async {
    mock((c) async => null);
    await pumpLab(t);
    expect(find.text('Lab'), findsOneWidget);
    expect(find.text('Experimental'), findsOneWidget);
    expect(find.text('Provider self-test'), findsOneWidget);
    // Clear ORT cache and the storage report moved to Settings -> Storage & Setup, and
    // Lab says where they went instead of keeping a second copy.
    expect(find.text('Clear ORT cache'), findsNothing);
    expect(t.takeException(), isNull);
    // The roadmap list is far below the fold; it must exist, which is what this checks.
    final scrollable = find.byType(Scrollable).first;
    await t.scrollUntilVisible(find.text('PLANNED, NOT BUILT'), 300,
        scrollable: scrollable);
    expect(find.text('PLANNED, NOT BUILT'), findsOneWidget);
  });

  testWidgets('self-test reports the engine summary and logs it', (t) async {
    mock((c) async {
      if (c.method == 'runSelfTest') {
        return <String, dynamic>{
          'ok': true,
          'summary': 'CPU 120.0 ms; NNAPI 118.0 ms, no better than CPU '
              '(likely a CPU fallback).',
        };
      }
      return null;
    });
    await pumpLab(t);
    await t.scrollUntilVisible(find.text('Run self-test'), 200,
        scrollable: find.byType(Scrollable).first);
    await t.tap(find.text('Run self-test'));
    await t.pumpAndSettle();
    // The conclusion, not just a number: that is the whole point of the probe.
    expect(
      find.textContaining('likely a CPU fallback'),
      findsOneWidget,
    );
    expect(find.text('LAB LOG'), findsOneWidget);
  });

  testWidgets('node trace says a tier was not attributed instead of showing zeroes',
      (t) async {
    mock((c) async {
      if (c.method == 'profileProviders') {
        return <String, dynamic>{
          'ok': true,
          'rows': <Map<String, dynamic>>[
            {
              'tier': 'neon',
              'ok': true,
              'summary': 'CPU 12 nodes 40 ms (100%); every node ran on CPU',
              'providers': <dynamic>[],
            },
            {
              'tier': 'nnapi',
              'ok': false,
              'summary': 'Profiler did not produce a trace.',
              'providers': <dynamic>[],
            },
          ],
        };
      }
      return null;
    });
    await pumpLab(t);
    await t.scrollUntilVisible(find.text('Trace providers'), 300,
        scrollable: find.byType(Scrollable).first);
    await t.tap(find.text('Trace providers'));
    await t.pumpAndSettle();

    // A tier with no trace must not be presented as a tier that measured 0 ms.
    expect(find.textContaining('NOT ATTRIBUTED'), findsOneWidget);
    expect(find.textContaining('every node ran on CPU'), findsOneWidget);
  });

  testWidgets('the roadmap does not claim a home for controls that were removed', (
    t,
  ) async {
    // Owner report after 111a: the "Planned, not built" card still said the mask inspector and
    // identity blender were "in the Video and V2 tabs, behind the flask icon". Both were deleted
    // from every tab builds ago. A roadmap may list what is not built; it must not point at a
    // control that does not exist.
    mock((c) async => null);
    await pumpLab(t);
    expect(
      find.textContaining('behind the flask icon', skipOffstage: false),
      findsNothing,
    );
    expect(
      find.textContaining('mask inspector', skipOffstage: false),
      findsNothing,
    );
    // The section itself must survive: this is a corrected sentence, not a deleted feature
    // list.
    expect(find.textContaining('Not built yet', skipOffstage: false), findsOneWidget);
  });
}
