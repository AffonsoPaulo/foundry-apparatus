package dev.affonso.foundryapparatus.core.runtime.visual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.ActiveRecipeState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Spec 003 US5: animated parts' progress, variables and events reach clients without a packet every tick. */
class PartDriveSyncTest {

    private static final Identifier R = Identifier.parse("ns:smelt");

    private static Optional<ActiveRecipeState> at(int elapsed, int duration) {
        return Optional.of(new ActiveRecipeState(R, elapsed, duration, 1, 0));
    }

    @Test
    void progressIsSentOnceAndExtrapolatedWhileItAdvances() {
        PartDriveSync.Sender sender = new PartDriveSync.Sender();
        PartDriveSync.Receiver receiver = new PartDriveSync.Receiver();
        Optional<PartDriveSync.Snapshot> first = sender.next(100, at(0, 40), true, Map.of(), List.of());
        assertTrue(first.isPresent(), "a recipe started");
        receiver.accept(first.get(), 100);
        for (int t = 1; t < 40; t++) {
            assertTrue(sender.next(100 + t, at(t, 40), true, Map.of(), List.of()).isEmpty(), "nothing to correct at tick " + t);
        }
        assertEquals(0.5, receiver.progress(120), 1e-9, "the client guesses 20 of 40");
        assertTrue(sender.next(140, Optional.empty(), false, Map.of(), List.of()).isPresent(), "the recipe ended");
    }

    @Test
    void pausingResumingAndDriftAreCorrected() {
        PartDriveSync.Sender sender = new PartDriveSync.Sender();
        PartDriveSync.Receiver receiver = new PartDriveSync.Receiver();
        receiver.accept(sender.next(0, at(0, 100), true, Map.of(), List.of()).orElseThrow(), 0);
        receiver.accept(sender.next(10, at(10, 100), false, Map.of(), List.of()).orElseThrow(), 10); // out of energy
        assertEquals(0.1, receiver.progress(50), 1e-9, "paused: the client holds still");
        assertTrue(sender.next(50, at(10, 100), false, Map.of(), List.of()).isEmpty(), "still paused, nothing new");
        receiver.accept(sender.next(51, at(11, 100), true, Map.of(), List.of()).orElseThrow(), 51);
        // a speed upgrade: elapsed runs ahead of the guess
        assertTrue(sender.next(52, at(12, 100), true, Map.of(), List.of()).isEmpty());
        assertTrue(sender.next(53, at(16, 100), true, Map.of(), List.of()).isPresent(), "drifted by more than 2 ticks");
        assertTrue(sender.next(54, at(17, 50), true, Map.of(), List.of()).isPresent(), "the duration changed");
    }

    @Test
    void variablesAreSentWhenTheyChangeAndEventsOnce() {
        PartDriveSync.Sender sender = new PartDriveSync.Sender();
        PartDriveSync.Receiver receiver = new PartDriveSync.Receiver();
        receiver.accept(sender.next(0, Optional.empty(), false, Map.of("rpm", 0.0), List.of()).orElseThrow(), 0);
        assertTrue(sender.next(1, Optional.empty(), false, Map.of("rpm", 0.0), List.of()).isEmpty());
        PartDriveSync.Snapshot changed = sender.next(2, Optional.empty(), false, Map.of("rpm", 600.0), List.of("kick")).orElseThrow();
        receiver.accept(changed, 2);
        assertEquals(600.0, receiver.variables().get("rpm"));
        assertEquals(Set.of("kick"), receiver.takeEvents(2));
        assertEquals(Set.of(), receiver.takeEvents(2), "an event plays once");
        assertTrue(sender.next(3, Optional.empty(), false, Map.of("rpm", 600.0), List.of("kick")).isPresent(), "a new firing is sent again");
    }

    @Test
    void longNamesAreLeftOutAndStaleOrPiledUpEventsAreDropped() {
        PartDriveSync.Sender sender = new PartDriveSync.Sender();
        String tooLong = "x".repeat(PartDriveSync.MAX_NAME + 1);
        PartDriveSync.Snapshot s = sender.next(0, Optional.empty(), false, Map.of(tooLong, 1.0, "ok", 2.0, "nan", Double.NaN),
                List.of(tooLong, "kick", "kick")).orElseThrow();
        assertEquals(Map.of("ok", 2.0), s.variables(), "only names that fit and finite values travel");
        assertEquals(List.of("kick"), s.events());

        PartDriveSync.Receiver receiver = new PartDriveSync.Receiver();
        for (int i = 0; i < 20; i++) {
            receiver.accept(new PartDriveSync.Snapshot(0, 0, false, Map.of(), List.of("e" + i)), 100);
        }
        assertEquals(PartDriveSync.MAX_EVENTS, receiver.takeEvents(100).size(), "off screen, events do not pile up");
        receiver.accept(new PartDriveSync.Snapshot(0, 0, false, Map.of(), List.of("old")), 100);
        assertEquals(Set.of(), receiver.takeEvents(100 + PartDriveSync.EVENT_STALE_TICKS + 1), "a stale event is not replayed");
    }

    @Test
    void aPlayerStartingToTrackGetsEverythingAgain() {
        PartDriveSync.Sender sender = new PartDriveSync.Sender();
        sender.next(0, at(0, 100), true, Map.of(), List.of());
        assertTrue(sender.next(1, at(1, 100), true, Map.of(), List.of()).isEmpty());
        sender.resend();
        assertTrue(sender.next(2, at(2, 100), true, Map.of(), List.of()).isPresent());
    }

    @Test
    void onlyNonStateDrivesNeedTheServer() {
        var snapshot = new dev.affonso.foundryapparatus.core.loader.FoundryPackLoader().loadStartup(
                java.nio.file.Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/examples/foundry_apparatus"),
                dev.affonso.foundryapparatus.core.loader.LoadEnvironment.defaults(), dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults());
        var turbine = snapshot.startupModels().machines().get(Identifier.parse("example:animated_turbine")).visual();
        assertTrue(PartDriveSync.needed(turbine));
        assertEquals(Set.of("rpm"), PartDriveSync.variables(turbine));
        var furnace = snapshot.startupModels().machines().get(Identifier.parse("example:electric_furnace")).visual();
        assertFalse(PartDriveSync.needed(furnace), "no parts: nothing is ever sent");
    }
}
