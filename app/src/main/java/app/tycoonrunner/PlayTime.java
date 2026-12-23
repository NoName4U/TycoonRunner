package app.tycoonrunner;

import in.dragonbra.javasteam.base.ClientMsgProtobuf;
import in.dragonbra.javasteam.enums.*;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver.CMsgClientGamesPlayed;
import java.io.*;
import java.util.function.Consumer;

/**
 * Tells Steam the game is running, so it counts the hours. Runs from {@code new} until {@link #stop}, reconnecting when the connection drops.
 * Steam signs an account off if it plays in two places, so this waits while the account is playing somewhere else. No Android code.
 */
final class PlayTime {
    interface SignIn { Steam open() throws IOException; }
    private final SignIn in; private final Consumer<String> log; private final Thread thread; private boolean stopped;
    PlayTime(SignIn in, Consumer<String> log) { this.in = in; this.log = log; thread = new Thread(this::run, "play time"); thread.setDaemon(true); thread.start(); }

    /** Returns at once. Steam is told in the background. */
    void stop() { synchronized (this) { stopped = true; notifyAll(); } }
    void join(long ms) throws InterruptedException { thread.join(ms); }
    /** True once stopped. */
    private synchronized boolean pause(long ms) { long end = System.nanoTime() + ms * 1000000; try { for (long left; !stopped && (left = (end - System.nanoTime()) / 1000000) > 0; ) wait(left); } catch (InterruptedException e) { stopped = true; } return stopped; }

    private void run() {
        for (long retry = 15000; !pause(0); retry = Math.min(retry * 2, 300000)) {
            try (Steam s = in.open()) {
                if (pause(3000)) return; // Steam says right after sign-in if the account is playing elsewhere
                boolean told = false;
                while (s.alive()) {
                    if (s.playingElsewhere()) { if (told) log.accept("play time: paused, playing on another device"); told = false; }
                    else if (!told) { send(s, true); told = true; retry = 15000; log.accept("play time: Steam told the game is running"); }
                    if (pause(1000)) { if (told && s.alive()) { send(s, false); log.accept("play time: Steam told the game stopped"); Thread.sleep(1000); } return; } // let it leave before disconnecting
                }
                log.accept("play time: lost the connection to Steam");
            } catch (Steam.SignInExpired e) { log.accept("play time: " + e.getMessage()); return;
            } catch (IOException | RuntimeException e) { log.accept("play time: " + e);
            } catch (InterruptedException e) { return; }
            if (pause(retry)) return;
        }
    }
    private static void send(Steam s, boolean playing) {
        ClientMsgProtobuf<CMsgClientGamesPlayed.Builder> m = new ClientMsgProtobuf<>(CMsgClientGamesPlayed.class, EMsg.ClientGamesPlayedWithDataBlob);
        m.getBody().setClientOsType(EOSType.AndroidUnknown.code()); if (playing) m.getBody().addGamesPlayed(CMsgClientGamesPlayed.GamePlayed.newBuilder().setGameId(Steam.GAME));
        s.client.send(m);
    }
}
