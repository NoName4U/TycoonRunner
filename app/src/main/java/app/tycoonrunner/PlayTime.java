package app.tycoonrunner;

import in.dragonbra.javasteam.base.ClientMsgProtobuf;
import in.dragonbra.javasteam.enums.*;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver.CMsgClientGamesPlayed;
import java.io.*;
import java.util.*;

/**
 * The game's link to Steam while it plays: tells Steam it is running, so the hours count, and unlocks achievements. Runs from {@code new} until {@link #stop}, reconnecting when the connection drops.
 * Steam signs an account off if it plays in two places, so this waits while the account is playing somewhere else. No Android code.
 */
final class PlayTime {
    interface SignIn { Steam open() throws IOException; }
    /** One run of the game. Outlives a PlayTime, since the game can leave the screen before its achievements are sent. */
    static final class Session {
        private final Set<String> ids = new LinkedHashSet<>(); private long counted; private int unlocked;
        synchronized void add(String id) { ids.add(id); }
        synchronized List<String> get() { return new ArrayList<>(ids); }
        synchronized void done(Collection<String> d, int fresh) { ids.removeAll(d); unlocked += fresh; }
        synchronized void count(long nanos) { counted += nanos; }
        synchronized long seconds() { return counted / 1000000000L; }
        synchronized int waiting() { return ids.size(); }
        synchronized int unlocked() { return unlocked; }
    }
    interface Report { void log(String s); /** Steam has confirmed these. */ default void achieved(Achievements.Result r) { } default void ended() { } }
    static final int CONNECTING = 0, COUNTING = 1, ELSEWHERE = 2, READY = 3, STOPPED = 4;
    volatile int state = CONNECTING; /** How Steam says friends see this account. */ volatile String shown = ""; private volatile long since;
    private final boolean hours, visible; private final Session session; private final Report report; private long tryAgain;
    private final SignIn in; private final Thread thread; private boolean stopped;
    /** {@code visible} shows the account online and in the game to friends, which needs {@code hours}. */
    PlayTime(SignIn in, boolean hours, boolean visible, Session session, Report report) { this.hours = hours; this.visible = visible; this.session = session; this.report = report; this.in = in; thread = new Thread(() -> { try { run(); } finally { pauseCount(); state = STOPPED; report.ended(); } }, "play time"); thread.setDaemon(true); thread.start(); }
    /** Seconds Steam has been told about in this session, so far. */
    long seconds() { long s = since; return session.seconds() + (s == 0 ? 0 : (System.nanoTime() - s) / 1000000000L); }
    private void pauseCount() { long s = since; since = 0; if (s != 0) session.count(System.nanoTime() - s); }

    /** Returns at once. Steam is told in the background. */
    void stop() { synchronized (this) { stopped = true; notifyAll(); } }
    void join(long ms) throws InterruptedException { thread.join(ms); }
    /** True once stopped. */
    private synchronized boolean pause(long ms) { long end = System.nanoTime() + ms * 1000000; try { for (long left; !stopped && (left = (end - System.nanoTime()) / 1000000) > 0; ) wait(left); } catch (InterruptedException e) { stopped = true; } return stopped; }

    private void run() {
        for (long retry = 15000; !pause(0); retry = Math.min(retry * 2, 300000)) {
            try (Steam s = in.open()) {
                if (pause(3000)) return; // Steam says right after sign-in if the account is playing elsewhere
                boolean told = false; shown = "";
                while (s.alive()) {
                    if (s.playingElsewhere()) { if (told) report.log("play time: paused, playing on another device"); told = false; pauseCount(); state = ELSEWHERE; }
                    else if (!told && hours) { if (visible) s.showOnline(); send(s, true); told = true; since = System.nanoTime(); state = COUNTING; retry = 15000; report.log("play time: Steam told the game is running"); }
                    else if (!hours) state = READY;
                    if (!shown.equals(s.shown())) report.log("play time: friends see " + (shown = s.shown()));
                    unlock(s);
                    if (pause(1000)) { tryAgain = 0; unlock(s); if (told && s.alive()) { send(s, false); pauseCount(); report.log("play time: Steam told the game stopped"); Thread.sleep(1000); } return; } // let it leave before disconnecting
                }
                report.log("play time: lost the connection to Steam");
            } catch (Steam.SignInExpired e) { report.log("play time: " + e.getMessage()); return;
            } catch (IOException | RuntimeException e) { report.log("play time: " + e);
            } catch (InterruptedException e) { return; }
            pauseCount(); state = CONNECTING; if (pause(retry)) return;
        }
    }
    private void unlock(Steam s) {
        List<String> ids = session.get(); if (ids.isEmpty() || !s.alive() || tryAgain != 0 && System.nanoTime() - tryAgain < 0) return;
        try {
            Achievements.Result r = new Achievements(s).unlock(ids); session.done(ids, r.fresh.size()); report.achieved(r);
            report.log("achievements: Steam has " + r.have + ", new " + r.fresh.size()); if (r.have.size() < ids.size()) { ids.removeAll(r.have); report.log("achievements: not on Steam " + ids); }
        } catch (IOException | RuntimeException e) { tryAgain = System.nanoTime() + 60000000000L; report.log("achievements: " + e); } // the game also sends them again next time a save is loaded
    }
    private static void send(Steam s, boolean playing) {
        ClientMsgProtobuf<CMsgClientGamesPlayed.Builder> m = new ClientMsgProtobuf<>(CMsgClientGamesPlayed.class, EMsg.ClientGamesPlayedWithDataBlob);
        m.getBody().setClientOsType(EOSType.AndroidUnknown.code()); if (playing) m.getBody().addGamesPlayed(CMsgClientGamesPlayed.GamePlayed.newBuilder().setGameId(Steam.GAME));
        s.client.send(m);
    }
}
