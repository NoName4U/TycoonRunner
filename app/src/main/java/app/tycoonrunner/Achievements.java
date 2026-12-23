package app.tycoonrunner;

import in.dragonbra.javasteam.base.*;
import in.dragonbra.javasteam.enums.*;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverUserstats.*;
import in.dragonbra.javasteam.steam.handlers.ClientMsgHandler;
import in.dragonbra.javasteam.types.KeyValue;
import java.io.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * The account's achievements for the game. Steam keeps up to 32 in one number and a write replaces the whole number, so a careless one would
 * lock achievements again. Every write starts from a fresh read, only ever adds, and is read back. No Android code.
 */
final class Achievements {
    static class Item { String id, title, about; boolean hidden, unlocked; int stat, bit; }
    /** What Steam holds now. */
    static class State {
        final Map<String, Item> items = new LinkedHashMap<>(); final Map<Integer, Integer> stats = new HashMap<>(); int crc;
        int unlocked() { int n = 0; for (Item i : items.values()) if (i.unlocked) n++; return n; }
    }
    /** {@code have} are the ids Steam now has, {@code fresh} the ones that weren't unlocked before. */
    static class Result { final Set<String> have = new LinkedHashSet<>(); final List<Item> fresh = new ArrayList<>(); State now; }
    interface Link { State read() throws IOException; /** False if someone else changed them since {@code from} was read. */ boolean write(State from, Map<Integer, Integer> values) throws IOException; }
    private final Link link;
    Achievements(Link l) { link = l; }
    Achievements(Steam s) { this(new Remote(s)); }

    State read() throws IOException { return link.read(); }
    /** Unlocks what isn't yet, and reports what Steam now has. Ids Steam doesn't know are left out. */
    Result unlock(Collection<String> ids) throws IOException {
        for (int t = 0; t < 3; t++) {
            State s = link.read(); Map<Integer, Integer> values = new HashMap<>(); Result out = new Result();
            for (String id : ids) { Item i = s.items.get(id); if (i == null) continue; out.have.add(id); if (!i.unlocked) { out.fresh.add(i); values.merge(i.stat, s.stats.getOrDefault(i.stat, 0) | 1 << i.bit, (a, b) -> a | b); } }
            out.now = s; if (values.isEmpty()) return out;
            if (!link.write(s, values)) continue; State now = link.read(); kept(s, now); for (String id : out.have) if (!now.items.get(id).unlocked) throw new IOException("Steam didn't unlock " + id); out.now = now; return out;
        }
        throw new IOException("Your achievements kept changing. Try again.");
    }
    /** Sends Steam exactly what it already has: tests unlocking without changing anything. */
    State rehearse() throws IOException {
        for (int t = 0; t < 3; t++) {
            State s = link.read(); Map<Integer, Integer> same = new HashMap<>(); for (Item i : s.items.values()) if (s.stats.containsKey(i.stat)) same.put(i.stat, s.stats.get(i.stat));
            if (same.isEmpty()) throw new IOException("You have no achievements yet, so there is nothing to test with");
            if (link.write(s, same)) { State now = link.read(); kept(s, now); return now; }
        }
        throw new IOException("Your achievements kept changing. Try again.");
    }
    private static void kept(State before, State now) throws IOException { for (Item i : before.items.values()) if (i.unlocked && !(now.items.containsKey(i.id) && now.items.get(i.id).unlocked)) throw new IOException("Steam no longer lists " + i.id + " as unlocked"); }

    static State parse(CMsgClientGetUserStatsResponse.Builder r, KeyValue schema) throws IOException {
        State s = new State(); s.crc = r.getCrcStats(); for (CMsgClientGetUserStatsResponse.Stats x : r.getStatsList()) s.stats.put(x.getStatId(), x.getStatValue());
        for (KeyValue stat : schema.get("stats").getChildren()) for (KeyValue b : stat.get("bits").getChildren()) {
            Item i = new Item(); i.id = b.get("name").getValue(); String bit = b.get("bit").getValue() != null ? b.get("bit").getValue() : b.getName(); if (i.id == null) continue;
            i.stat = Integer.parseInt(stat.getName()); i.bit = Integer.parseInt(bit); if (i.bit < 0 || i.bit > 31) throw new IOException("Steam sent an unexpected achievement list");
            i.title = words(b.get("display").get("name"), i.id); i.about = words(b.get("display").get("desc"), ""); i.hidden = "1".equals(b.get("display").get("hidden").getValue()); i.unlocked = (s.stats.getOrDefault(i.stat, 0) >>> i.bit & 1) == 1; s.items.put(i.id, i);
        }
        if (s.items.isEmpty()) throw new IOException("Steam sent no achievement list");
        // Unlock times are a second record of the same thing. If they disagree, the numbers can't be trusted as a base for writing.
        for (CMsgClientGetUserStatsResponse.Achievement_Blocks k : r.getAchievementBlocksList()) for (int b = 0; b < k.getUnlockTimeCount() && b < 32; b++)
            if (k.getUnlockTime(b) != 0 && (s.stats.getOrDefault(k.getAchievementId(), 0) >>> b & 1) == 0) throw new IOException("Steam's achievement records don't agree, so nothing was changed");
        return s;
    }
    private static String words(KeyValue k, String none) { String v = k.get("english").getValue() != null ? k.get("english").getValue() : k.getValue(); return v == null || v.isEmpty() ? none : v; }

    /** JavaSteam can read achievements but not store them, and its reader hides mistakes in the list, so both are done here. */
    static final class Replies extends ClientMsgHandler {
        volatile CompletableFuture<IPacketMsg> next;
        @Override public void handleMsg(IPacketMsg m) { CompletableFuture<IPacketMsg> f = next; if (f != null && (m.getMsgType() == EMsg.ClientGetUserStatsResponse || m.getMsgType() == EMsg.ClientStoreUserStatsResponse)) f.complete(m); }
    }
    private static final class Remote implements Link {
        private final Steam steam; Remote(Steam s) { steam = s; }
        private IPacketMsg ask(IClientMsg m, EMsg want) throws IOException {
            CompletableFuture<IPacketMsg> f = new CompletableFuture<>(); steam.stats.next = f; steam.client.send(m);
            try { IPacketMsg r = steam.await(f, 30); if (r.getMsgType() != want) throw new IOException("Steam's answers came out of order"); return r; } finally { steam.stats.next = null; }
        }
        @Override public State read() throws IOException {
            ClientMsgProtobuf<CMsgClientGetUserStats.Builder> q = new ClientMsgProtobuf<>(CMsgClientGetUserStats.class, EMsg.ClientGetUserStats); q.setSourceJobID(steam.client.getNextJobID()); q.getBody().setGameId(Steam.GAME).setSteamIdForUser(steam.me()).setSchemaLocalVersion(-1);
            CMsgClientGetUserStatsResponse.Builder r = new ClientMsgProtobuf<CMsgClientGetUserStatsResponse.Builder>(CMsgClientGetUserStatsResponse.class, ask(q, EMsg.ClientGetUserStatsResponse)).getBody();
            if (r.getEresult() != EResult.OK.code() || r.getGameId() != Steam.GAME) throw new IOException("Steam didn't send your achievements (" + EResult.from(r.getEresult()) + ")");
            KeyValue k = new KeyValue(); if (r.getSchema().isEmpty() || !k.tryReadAsBinary(new ByteArrayInputStream(r.getSchema().toByteArray()))) throw new IOException("Couldn't read Steam's achievement list"); return parse(r, k);
        }
        @Override public boolean write(State from, Map<Integer, Integer> values) throws IOException {
            for (Map.Entry<Integer, Integer> e : values.entrySet()) { int old = from.stats.getOrDefault(e.getKey(), 0); if ((old & ~e.getValue()) != 0) throw new IllegalStateException("would lock an achievement"); }
            ClientMsgProtobuf<CMsgClientStoreUserStats2.Builder> q = new ClientMsgProtobuf<>(CMsgClientStoreUserStats2.class, EMsg.ClientStoreUserStats2); q.setSourceJobID(steam.client.getNextJobID()); q.getBody().setGameId(Steam.GAME).setSettorSteamId(steam.me()).setSetteeSteamId(steam.me()).setCrcStats(from.crc).setExplicitReset(false);
            for (Map.Entry<Integer, Integer> e : values.entrySet()) q.getBody().addStats(CMsgClientStoreUserStats2.Stats.newBuilder().setStatId(e.getKey()).setStatValue(e.getValue()));
            CMsgClientStoreUserStatsResponse.Builder r = new ClientMsgProtobuf<CMsgClientStoreUserStatsResponse.Builder>(CMsgClientStoreUserStatsResponse.class, ask(q, EMsg.ClientStoreUserStatsResponse)).getBody();
            if (r.getStatsOutOfDate()) return false; if (r.getEresult() != EResult.OK.code() || r.getStatsFailedValidationCount() > 0) throw new IOException("Steam didn't accept the achievement (" + EResult.from(r.getEresult()) + ")"); return true;
        }
    }
}
