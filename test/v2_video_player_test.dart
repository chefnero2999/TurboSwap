import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/widgets/v2_video_player.dart';
import 'package:turboswap/widgets/video_transport_bar.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets(
    'comparison creates two players, mutes result and controls both',
    (t) async {
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      final params = <Map>[];
      final calls = <String>[];
      final seeks = <int>[];
      final channels = <MethodChannel>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
        call,
      ) async {
        if (call.method == 'create') {
          final args = call.arguments as Map;
          final id = args['id'] as int;
          final bytes = args['params'] as Uint8List;
          final decoded = const StandardMessageCodec().decodeMessage(
            ByteData.sublistView(bytes),
          ) as Map;
          params.add(decoded);
          final ch = MethodChannel('turboswap/video_player_$id');
          channels.add(ch);
          messenger.setMockMethodCallHandler(ch, (call) async {
            calls.add('$id:${call.method}');
            if (call.method == 'seekAndWait') {
              seeks.add((call.arguments as Map)['ms'] as int);
            }
            if (call.method == 'state') {
              return {'prepared': true, 'durationMs': 5000, 'playing': false};
            }
            return true;
          });
          return id;
        }
        return null;
      });
      addTearDown(() {
        messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
        for (final ch in channels) {
          messenger.setMockMethodCallHandler(ch, null);
        }
      });
      await t.pumpWidget(
        const MaterialApp(
          home: Scaffold(
            body: Center(
              child: SizedBox(
                width: 320,
              // The app gives the player a fixed-height box: about 45% of a phone screen.
              height: 420,
                child: V2VideoPlayer(
                  input: 'content://video',
                  output: '/private/result.mp4',
                ),
              ),
            ),
          ),
        ),
      );
      await t.pumpAndSettle();
      expect(find.text('Side by side'), findsOneWidget);
      await t.tap(find.text('Side by side'));
      await t.pumpAndSettle();
      final recent = params.sublist(params.length - 2);
      expect(recent[0]['source'], 'content://video');
      expect(recent[0]['muted'], false);
      expect(recent[1]['source'], '/private/result.mp4');
      expect(recent[1]['muted'], true);
      expect(find.textContaining('Approximate sync'), findsOneWidget);
      await t.tap(find.byTooltip('Play'));
      await t.pump();
      expect(calls.where((c) => c.endsWith(':play')).length, 2);
      expect(calls.where((c) => c.endsWith(':seekAndWait')).length, 2);
      await t.tap(find.byTooltip('Forward 10 seconds'));
      await t.pumpAndSettle();
      expect(seeks.sublist(seeks.length - 2), [5000, 5000]);
      // A short output finishing must also stop the longer original side.
      final beforeId = int.parse(
        calls.firstWhere((c) => c.endsWith(':play')).split(':').first,
      );
      final followerChannel = channels.last.name;
      await messenger.handlePlatformMessage(
        followerChannel,
        const StandardMethodCodec().encodeMethodCall(
          const MethodCall('onProgress', {
            'positionMs': 5000,
            'durationMs': 5000,
            'playing': false,
          }),
        ),
        null,
      );
      await t.pump();
      expect(calls, contains('$beforeId:pause'));
      expect(find.byTooltip('Play'), findsOneWidget);
      await t.tap(find.widgetWithText(ChoiceChip, 'After'));
      await t.pumpAndSettle();
      expect(seeks.last, 5000);
      expect(t.takeException(), isNull);
    },
  );
  testWidgets('side-by-side waits for both asynchronous seeks before play', (
    t,
  ) async {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final seeks = <Completer<bool>>[];
    final commands = <String>[];
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
      call,
    ) async {
      if (call.method == 'resize') return {'width': 320.0, 'height': 420.0};
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'] as int;
      final ch = MethodChannel('turboswap/video_player_$id');
      channels.add(ch);
      messenger.setMockMethodCallHandler(ch, (call) async {
        commands.add('$id:${call.method}');
        if (call.method == 'state') {
          return {'prepared': true, 'durationMs': 5000, 'playing': false};
        }
        if (call.method == 'seekAndWait') {
          final completer = Completer<bool>();
          seeks.add(completer);
          return completer.future;
        }
        return true;
      });
      return id;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });
    await t.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: Center(
            child: SizedBox(
              width: 320,
              // The app gives the player a fixed-height box: about 45% of a phone screen.
              height: 420,
              child: V2VideoPlayer(input: 'content://clip', output: '/result'),
            ),
          ),
        ),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.text('Side by side'));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Play'));
    await t.pump();
    expect(seeks.length, 2);
    expect(commands.where((x) => x.endsWith(':play')), isEmpty);
    seeks[0].complete(true);
    await t.pump();
    expect(commands.where((x) => x.endsWith(':play')), isEmpty);
    seeks[1].complete(true);
    await t.pump();
    await t.pump();
    expect(commands.where((x) => x.endsWith(':play')).length, 2);
  });
  testWidgets('a failed player start pauses both sides and asks for reload', (
    t,
  ) async {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final commands = <String>[];
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
      call,
    ) async {
      if (call.method == 'resize') return {'width': 320.0, 'height': 420.0};
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'] as int;
      final channel = MethodChannel('turboswap/video_player_$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (call) async {
        commands.add('$id:${call.method}');
        if (call.method == 'state') {
          return {'prepared': true, 'durationMs': 5000};
        }
        if (call.method == 'play') {
          return channel == channels.last ? false : true;
        }
        return true;
      });
      return id;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });
    await t.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: Center(
            child: SizedBox(
              width: 320,
              // The app gives the player a fixed-height box: about 45% of a phone screen.
              height: 420,
              child: V2VideoPlayer(input: 'content://clip', output: '/result'),
            ),
          ),
        ),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.text('Side by side'));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Play'));
    await t.pumpAndSettle();
    expect(commands.where((c) => c.endsWith(':pause')).length, 2);
    expect(find.textContaining('playback could not start'), findsOneWidget);
    expect(find.byTooltip('Play'), findsOneWidget);
    expect(t.takeException(), isNull);
  });
  testWidgets('failed seek does not start either side', (t) async {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final commands = <String>[];
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
      call,
    ) async {
      if (call.method == 'resize') return {'width': 320.0, 'height': 420.0};
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'] as int;
      final ch = MethodChannel('turboswap/video_player_$id');
      channels.add(ch);
      messenger.setMockMethodCallHandler(ch, (call) async {
        commands.add(call.method);
        if (call.method == 'state') {
          return {'prepared': true, 'durationMs': 5000};
        }
        if (call.method == 'seekAndWait') return false;
        return true;
      });
      return id;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final c in channels) {
        messenger.setMockMethodCallHandler(c, null);
      }
    });
    await t.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: Center(
            child: SizedBox(
              width: 320,
              // The app gives the player a fixed-height box: about 45% of a phone screen.
              height: 420,
              child: V2VideoPlayer(input: 'content://clip', output: '/result'),
            ),
          ),
        ),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.text('Side by side'));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Play'));
    await t.pumpAndSettle();
    expect(commands, isNot(contains('play')));
    expect(find.textContaining('Preview seek failed'), findsOneWidget);
    final oldCount = channels.length;
    await t.tap(find.text('Reload preview'));
    await t.pumpAndSettle();
    expect(channels.length, greaterThan(oldCount));
    expect(find.textContaining('Preview seek failed'), findsNothing);
  });

  testWidgets('picture is exactly pictureHeight and the transport bar sits below it', (t) async {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
      call,
    ) async {
      if (call.method == 'resize') return {'width': 320.0, 'height': 300.0};
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'] as int;
      final ch = MethodChannel('turboswap/video_player_$id');
      messenger.setMockMethodCallHandler(ch, (c) async {
        if (c.method == 'state') return {'prepared': true, 'durationMs': 5000};
        return true;
      });
      return null;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
    });
    await t.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: Center(
            child: SizedBox(
              width: 320,
              child: V2VideoPlayer(
                input: 'content://clip',
                output: '/result',
                pictureHeight: 300,
              ),
            ),
          ),
        ),
      ),
    );
    await t.pump();
    final picture = find.descendant(
      of: find.byType(V2VideoPlayer),
      matching: find.byType(ClipRRect),
    ).first;
    expect(t.getSize(picture).height, 300);
    final bar = find.byType(VideoTransportBar);
    expect(bar, findsOneWidget);
    expect(t.getTopLeft(bar).dy, greaterThanOrEqualTo(t.getBottomLeft(picture).dy - 0.5));
    expect(t.takeException(), isNull);
  });
}
