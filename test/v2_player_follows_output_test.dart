import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/widgets/v2_video_player.dart';

/// Regression: importing a clip sets the player to 'Before' (no render exists yet). Before this
/// test existed, a new output path reset the players but left the mode on 'Before', so the tab
/// kept showing the un-swapped target clip even though the render had completed - which is the
/// "frozen thumbnail" report. The mode must follow the output path.
void main() {
  Widget host(String? output) => MaterialApp(
        home: Scaffold(
          body: V2VideoPlayer(
            key: const ValueKey('/target.mp4'),
            input: '/target.mp4',
            output: output,
          ),
        ),
      );

  testWidgets('a completed render moves the player onto the swapped result', (t) async {
    // Clip imported, nothing rendered: the player must show the target clip.
    await t.pumpWidget(host(null));
    await t.pump();
    // No mode chips at all until a render exists. ('Before' also appears as the pane label
    // inside the video surface, so assert on the chips specifically.)
    expect(
      find.ancestor(of: find.text('Before'), matching: find.byType(ChoiceChip)),
      findsNothing,
      reason: 'chips hidden until a render exists',
    );

    // Render finishes: the parent rebuilds with an output path.
    await t.pumpWidget(host('/out/swapped.mp4'));
    await t.pump();

    // The mode chips now exist, and the selected chip must be After - not Before.
    final after = t.widget<ChoiceChip>(
      find.ancestor(of: find.text('After'), matching: find.byType(ChoiceChip)),
    );
    final before = t.widget<ChoiceChip>(
      find.ancestor(of: find.text('Before'), matching: find.byType(ChoiceChip)),
    );
    expect(after.selected, isTrue, reason: 'the player follows the new output');
    expect(before.selected, isFalse);
  });
}
