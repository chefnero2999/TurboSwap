package com.neroturbo.swap.v2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class FaceLockTrackerTest {

    /** A face centred at (cx, cy) with eye distance 0.1 (frame-width units). */
    private static float[] face(float cx, float cy) {
        float h = 0.05f;
        return new float[] {
            cx - h, cy - 0.02f,
            cx + h, cy - 0.02f,
            cx, cy + 0.02f,
            cx - 0.03f, cy + 0.06f,
            cx + 0.03f, cy + 0.06f
        };
    }

    private static List<float[]> list(float[]... faces) {
        return new ArrayList<>(Arrays.asList(faces));
    }

    // Embeddings: the picked person is axis 0; a stranger is axis 1 (orthogonal, cosine 0).
    private static final float[] PICKED = {1f, 0f, 0f, 0f};
    private static final float[] STRANGER = {0f, 1f, 0f, 0f};
    /** Same person, slightly different look: cosine about 0.94 with PICKED. */
    private static final float[] PICKED_LATER = {0.94f, 0.34f, 0f, 0f};

    // ---- position fallback (no reference embedding) ----

    @Test
    public void positionPicksTheSameFaceAsTheSeedWhenTwoPeopleAreOnScreen() {
        float[] seed = face(0.3f, 0.4f);
        FaceLockTracker t = new FaceLockTracker(seed);
        float[] hit = t.select(list(face(0.75f, 0.4f), seed));
        assertArrayEquals(seed, hit, 1e-6f);
    }

    @Test
    public void positionFollowsSmallMotionFrameToFrame() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f));
        assertNotNull(t.select(list(face(0.32f, 0.41f), face(0.8f, 0.4f))));
        float[] step2 = face(0.34f, 0.42f);
        assertArrayEquals(step2, t.select(list(step2, face(0.8f, 0.4f))), 1e-6f);
    }

    @Test
    public void positionReturnsNullWhenOnlyOtherPeopleAreVisible() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f));
        assertNull(t.select(list(face(0.8f, 0.4f), face(0.1f, 0.9f))));
    }

    @Test
    public void rejectsAFaceOfVeryDifferentSize() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f));
        float[] big = {0.2f, 0.3f, 0.45f, 0.3f, 0.32f, 0.5f, 0.22f, 0.7f, 0.42f, 0.7f};
        assertNull(t.select(list(big)));
    }

    @Test
    public void rejectsShortSeed() {
        try {
            new FaceLockTracker(new float[4]);
            throw new AssertionError("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals("lock seed needs 10 floats", expected.getMessage());
        }
    }

    // ---- hard lock: identity ----

    @Test
    public void identityLocksThePickedPersonNotThePositionallyNearestFace() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        float[] picked = face(0.8f, 0.4f);   // picked person stands far from the seed spot
        float[] stranger = face(0.3f, 0.4f); // a stranger stands exactly where the seed was
        float[] hit = t.select(list(stranger, picked), Arrays.asList(STRANGER, PICKED));
        assertArrayEquals(picked, hit, 1e-6f);
        assertTrue(t.lastSimilarity() > 0.99f);
    }

    @Test
    public void identityDoesNotSwapAStrangerWhoAppearsAfterThePickedPersonLeft() {
        // The reported failure: the picked person (face 1 from 1-10 s) is gone; someone else
        // appears where they stood. Nothing may be swapped.
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        assertNotNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(PICKED)));
        for (int frame = 0; frame < 300; frame++) { // about 10 s at 30 fps
            float[] hit = t.select(list(face(0.3f, 0.4f)), Arrays.asList(STRANGER));
            assertNull("frame " + frame, hit);
        }
        assertTrue(Float.isNaN(t.lastSimilarity()));
    }

    @Test
    public void identityResumesWhenThePickedPersonReturnsAtAnyPosition() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        assertNotNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(PICKED)));
        assertNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(STRANGER)));
        float[] back = face(0.7f, 0.2f); // far from where they were, still the same person
        assertArrayEquals(back, t.select(list(face(0.3f, 0.4f), back), Arrays.asList(STRANGER, PICKED_LATER)), 1e-6f);
    }

    @Test
    public void identityBelowThresholdIsNotTheLockedPerson() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        // Cosine about 0.2: below IDENTITY_MIN (0.35)
        float[] weak = {0.2f, 0.98f, 0f, 0f};
        assertNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(weak)));
    }

    @Test
    public void identityIgnoresMissingEmbeddings() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        assertNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList((float[]) null)));
        assertNull(t.select(list(face(0.3f, 0.4f)), null));
        assertFalse(t.select(list(face(0.3f, 0.4f)), Arrays.asList(PICKED)) == null);
    }

    @Test
    public void hasIdentityReportsWhichMode() {
        assertTrue(new FaceLockTracker(face(0.3f, 0.4f), PICKED).hasIdentity());
        assertFalse(new FaceLockTracker(face(0.3f, 0.4f)).hasIdentity());
    }

    // ---- gallery of looks (turns and lighting) ----

    /** A look 37 degrees from the picked person: cosine 0.80 with them, learnable. */
    private static final float[] PROFILE = {0.8f, 0.6f, 0f, 0f};
    /** Turned further: cosine 0.34 with the picked face (below IDENTITY_MIN), 0.84 with PROFILE. */
    private static final float[] TURNED = {0.342f, 0.9397f, 0f, 0f};

    @Test
    public void turnedFaceMatchesThroughALearnedLook() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        assertNotNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(PROFILE)));
        assertEquals(2, t.lookCount());
        float[] turned = face(0.6f, 0.3f);
        assertArrayEquals(turned, t.select(list(turned), Arrays.asList(TURNED)), 1e-6f);
        assertTrue(t.lastSimilarity() >= FaceLockTracker.IDENTITY_MIN);
    }

    @Test
    public void strangerResemblingOnlyALearnedLookIsRejected() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        assertNotNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(PROFILE)));
        // Matches the learned profile at 0.8, but not the picked person at all (0.0).
        assertNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(STRANGER)));
    }

    @Test
    public void weakMatchDoesNotTeachANewLook() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        float[] weakButMatching = {0.4f, 0.9165f, 0f, 0f}; // 0.4 to the picked face: matches, not confident
        assertNotNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(weakButMatching)));
        assertEquals(1, t.lookCount());
    }

    @Test
    public void nearDuplicateOfAKnownLookIsNotStored() {
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), PICKED);
        assertNotNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(PICKED_LATER)));
        assertEquals(1, t.lookCount());
    }

    @Test
    public void galleryIsBoundedAndKeepsThePickedFace() {
        float[] picked = new float[16];
        picked[0] = 1f;
        FaceLockTracker t = new FaceLockTracker(face(0.3f, 0.4f), picked);
        for (int k = 1; k <= 14; k++) {
            // 0.7 to the picked face, and 0.49 to every other look: each one is learnable.
            float[] look = new float[16];
            look[0] = 0.7f;
            look[k] = 0.714f;
            assertNotNull("look " + k, t.select(list(face(0.3f, 0.4f)), Arrays.asList(look)));
        }
        assertEquals(FaceLockTracker.MAX_LOOKS, t.lookCount());
        // The picked face itself still identifies the person.
        assertNotNull(t.select(list(face(0.3f, 0.4f)), Arrays.asList(picked)));
    }

    // ---- several picked faces (up to three) ----

    /** A second locked person: axis 2, orthogonal to PICKED and STRANGER. */
    private static final float[] SECOND = {0f, 0f, 1f, 0f};

    @Test
    public void everyPickedFaceIsLockedAndAStrangerIsNot() {
        FaceLockTracker t = FaceLockTracker.withPicks(face(0.3f, 0.4f), Arrays.asList(PICKED, SECOND));
        float[] second = face(0.8f, 0.4f);
        float[] hit = t.select(list(face(0.3f, 0.4f), second), Arrays.asList(STRANGER, SECOND));
        assertArrayEquals(second, hit, 1e-6f);
        assertNull(t.select(list(face(0.5f, 0.5f)), Arrays.asList(STRANGER)));
        assertEquals(2, t.lookCount());
    }
}
