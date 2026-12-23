package app.tycoonrunner;

import in.dragonbra.javasteam.enums.*;
import in.dragonbra.javasteam.networking.steam3.*;
import in.dragonbra.javasteam.networking.steam3.Connection;
import in.dragonbra.javasteam.steam.handlers.steamfriends.callback.PersonaStateCallback;
import in.dragonbra.javasteam.steam.authentication.*;
import in.dragonbra.javasteam.steam.cdn.*;
import in.dragonbra.javasteam.steam.handlers.steamapps.*;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.*;
import in.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent;
import in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.callback.ServiceMethodResponse;
import in.dragonbra.javasteam.steam.handlers.steamuser.*;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.*;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.*;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.types.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.zip.ZipInputStream;
import kotlinx.coroutines.Deferred;
import kotlinx.coroutines.GlobalScope;
import kotlinx.coroutines.future.FutureKt;
import okhttp3.*;

/** One connection to Steam: QR sign-in and downloading depots. Blocking, so use it off the main thread. No Android code, so it also runs on a desktop JVM. */
final class Steam implements Closeable {
    static final int GAME = 239820;
    static class Account { final String name, token; Account(String n, String t) { name = n; token = t; } }
    /** Steam no longer accepts the saved sign-in. */
    static class SignInExpired extends IOException { SignInExpired(String m) { super(m); } }
    static class Depot { int id; long manifest; }

    final OkHttpClient http = new OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build();
    final SteamClient client; private final CallbackManager callbacks; private final Thread pump;
    private final CompletableFuture<Void> connected = new CompletableFuture<>(); private final CompletableFuture<EResult> loggedOn = new CompletableFuture<>();
    final Achievements.Replies stats = new Achievements.Replies();
    private volatile CompletableFuture<?> waiting; private volatile boolean open = true; private int tries; private volatile Throwable failure; private volatile boolean gone, elsewhere;

    static Steam connect() throws IOException {
        for (int t = 1; ; t++) { // now and then an attempt gets no answer at all, and a fresh one works
            Steam s = new Steam();
            try { s.await(s.connected, 20); return s; } catch (InterruptedIOException e) { s.close(); throw e; } catch (IOException e) { s.close(); if (t == 3 || !(e.getCause() instanceof TimeoutException)) throw new IOException("Couldn't reach Steam. Check your internet connection.", e); }
        }
    }
    private Steam() {
        client = new SteamClient(SteamConfiguration.create(b -> { b.withHttpClient(http); b.withProtocolTypes(ProtocolTypes.WEB_SOCKET); b.withConnectionFactory((c, t) -> new Socket(http, e -> failure = e)); }));
        client.addHandler(stats); callbacks = new CallbackManager(client);
        callbacks.subscribe(ConnectedCallback.class, c -> connected.complete(null));
        callbacks.subscribe(DisconnectedCallback.class, c -> {
            if (open && !connected.isDone() && ++tries < 8) { client.connect(); return; } // JavaSteam remembers which servers failed
            gone = true; IOException e = new IOException("Steam closed the connection", failure); connected.completeExceptionally(e); loggedOn.completeExceptionally(e); CompletableFuture<?> w = waiting; if (w != null) w.completeExceptionally(e);
        });
        callbacks.subscribe(LoggedOnCallback.class, c -> loggedOn.complete(c.getResult()));
        callbacks.subscribe(PersonaStateCallback.class, c -> { if (c.getStatusFlags().contains(EClientPersonaStateFlag.Status) && client.getSteamID() != null && c.getFriendId().convertToUInt64() == client.getSteamID().convertToUInt64()) shown = c.getState() + ", game " + c.getGameAppID(); });
        callbacks.subscribe(PlayingSessionStateCallback.class, c -> elsewhere = c.isPlayingBlocked());
        pump = new Thread(() -> { while (open) callbacks.runWaitCallbacks(500L); }, "steam"); pump.setDaemon(true); pump.start();
        client.connect();
    }
    @Override public void close() { open = false; try { client.disconnect(); } catch (RuntimeException e) { /* already closed */ } http.dispatcher().executorService().shutdown(); http.connectionPool().evictAll(); }

    /** Whether the account is in a game on another device. */
    private volatile String shown = "";
    /** How Steam last said this account looks to friends. Empty until it says. */
    String shown() { return shown; }
    /** Signing in alone leaves an account looking offline, and Steam shows no game for offline accounts. Lasts until the connection closes: setting it back could change what a PC signed in at the same time shows. */
    void showOnline() { client.getHandler(in.dragonbra.javasteam.steam.handlers.steamfriends.SteamFriends.class).setPersonaState(EPersonaState.Online); }
    boolean playingElsewhere() { return elsewhere; }
    boolean alive() { return open && !gone; }
    long me() { return client.getSteamID().convertToUInt64(); }
    /** Calls one of Steam's services and returns the reply. */
    <T extends com.google.protobuf.GeneratedMessage.Builder<T>> T call(AsyncJobSingle<ServiceMethodResponse<T>> job, String what) throws IOException {
        ServiceMethodResponse<T> r = await(job.toFuture(), 30); if (r.getResult() != EResult.OK) throw new IOException("Steam didn't " + what + " (" + r.getResult() + ")"); return r.getBody();
    }
    <T> T await(CompletableFuture<T> f, long secs) throws IOException {
        waiting = f;
        try { return f.get(secs, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Cancelled"); }
        catch (TimeoutException | CancellationException e) { throw new IOException("Steam didn't answer in time", e); }
        catch (ExecutionException e) { Throwable c = e.getCause(); throw c instanceof IOException ? (IOException) c : new IOException(String.valueOf(c.getMessage()), c); }
        finally { waiting = null; }
    }
    private <T> T await(Deferred<? extends T> d, long secs) throws IOException { return await(FutureKt.<T>asCompletableFuture(d), secs); }

    // ---- signing in ----
    /** Shows QR links through {@code qr} (Steam replaces them every so often) until one is approved in the Steam app. Interrupt the thread to cancel. */
    Account signIn(String device, Consumer<String> qr) throws IOException {
        AuthSessionDetails d = new AuthSessionDetails(); d.deviceFriendlyName = device; d.persistentSession = true;
        QrAuthSession s; try { s = await(new SteamAuthentication(client).beginAuthSessionViaQR(d), 30); } catch (AuthenticationException e) { throw new IOException(e); }
        s.setChallengeUrlChanged(x -> qr.accept(x.getChallengeUrl())); qr.accept(s.getChallengeUrl());
        // One poll at a time, so cancelling really stops asking Steam.
        for (long end = System.nanoTime() + TimeUnit.MINUTES.toNanos(5); System.nanoTime() < end; ) {
            AuthPollResult r; try { r = await(s.pollAuthSessionStatus(), 30); } catch (AuthenticationException e) { throw new IOException(e); }
            if (r != null) return new Account(r.getAccountName(), r.getRefreshToken());
            try { Thread.sleep(Math.max(1000, (long) (s.getPollingInterval() * 1000))); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Cancelled"); }
        }
        throw new IOException("The code wasn't approved in time. Try again.");
    }
    void logOn(Account a, String device) throws IOException { logOn(a, device, false); }
    /** Steam ends a session when another signs in with the same id, so the one that runs beside the game has its own. */
    void logOn(Account a, String device, boolean playing) throws IOException {
        LogOnDetails d = new LogOnDetails(); d.setUsername(a.name); d.setAccessToken(a.token); d.setShouldRememberPassword(true); d.setMachineName(device);
        d.setLoginID(playing ? 0x54524E53 : 0x54524E52); // our own id, so signing in here doesn't end the PC's session
        client.getHandler(SteamUser.class).logOn(d); check(await(loggedOn, 30));
    }
    void logOnAnonymous() throws IOException { client.getHandler(SteamUser.class).logOnAnonymous(new AnonymousLogOnDetails()); check(await(loggedOn, 30)); }
    private static void check(EResult r) throws IOException {
        if (r == EResult.OK) return;
        if (r == EResult.InvalidPassword || r == EResult.AccessDenied || r == EResult.Expired || r == EResult.Revoked || r == EResult.InvalidSignature || r == EResult.AccountLogonDenied) throw new SignInExpired("Your Steam sign-in has expired. Sign in again.");
        throw new IOException("Steam refused the sign-in (" + r + ")");
    }

    // ---- finding the game ----
    /** The Windows depots on the public branch: the PC version is the one the app runs. */
    List<Depot> depots(int app) throws IOException {
        SteamApps apps = client.getHandler(SteamApps.class);
        Long token = await(apps.picsGetAccessTokens(app, null).toFuture(), 30).getAppTokens().get(app);
        KeyValue all = null;
        for (PICSProductInfoCallback c : await(apps.picsGetProductInfo(new PICSRequest(app, token == null ? 0 : token), null, false).toFuture(), 60).getResults()) { PICSProductInfo i = c.getApps().get(app); if (i != null) all = i.getKeyValues().get("depots"); }
        if (all == null) throw new IOException("Steam returned no details for the game");
        List<Depot> out = new ArrayList<>();
        for (KeyValue k : all.getChildren()) {
            if (k.getName() == null || !k.getName().matches("\\d+") || k.get("depotfromapp").getValue() != null || k.get("dlcappid").getValue() != null) continue;
            String os = k.get("config").get("oslist").getValue(), lang = k.get("config").get("language").getValue();
            if (os != null && !os.isEmpty() && !os.contains("windows") || lang != null && !lang.isEmpty() && !lang.equals("english")) continue;
            KeyValue pub = k.get("manifests").get("public"); String gid = pub.get("gid").getValue() != null ? pub.get("gid").getValue() : pub.getValue();
            if (gid == null) continue;
            Depot d = new Depot(); d.id = Integer.parseInt(k.getName()); d.manifest = Long.parseUnsignedLong(gid); out.add(d);
        }
        if (out.isEmpty()) throw new IOException("Steam lists no Windows files for the game");
        return out;
    }
    /** Identifies a build, to tell whether an update is available. */
    static String build(List<Depot> ds) { StringBuilder b = new StringBuilder(); for (Depot d : ds) b.append(d.id).append(':').append(Long.toUnsignedString(d.manifest)).append('\n'); return b.toString(); }

    // ---- downloading ----
    private static class Item { FileData f; File to; int depot; byte[] key; }
    /**
     * Fills {@code to} with the depots' files that {@code wanted} accepts. Files already there, or in {@code have}, are reused when their
     * hash matches, so an interrupted download resumes and an update only fetches what changed.
     */
    void download(int app, List<Depot> depots, File to, File have, Predicate<String> wanted, BiConsumer<Long, Long> progress) throws IOException {
        SteamContent content = client.getHandler(SteamContent.class); SteamApps apps = client.getHandler(SteamApps.class);
        List<String> servers = new ArrayList<>();
        for (Server s : await(content.getServersForSteamPipe(null, 20, GlobalScope.INSTANCE), 30))
            if (("CDN".equals(s.getType()) || "SteamCache".equals(s.getType())) && !s.getSteamChinaOnly() && (s.getAllowedAppIds().length == 0 || Arrays.stream(s.getAllowedAppIds()).anyMatch(i -> i == app))) { String h = s.getVHost() != null && !s.getVHost().isEmpty() ? s.getVHost() : s.getHost(); if (h != null && !servers.contains(h)) servers.add(h); }
        if (servers.isEmpty()) throw new IOException("Steam offered no download servers");
        Map<String, Item> items = new LinkedHashMap<>(); // a later depot replaces an earlier one's file
        for (Depot d : depots) {
            DepotKeyCallback k = await(apps.getDepotDecryptionKey(d.id, app).toFuture(), 30);
            if (k.getResult() != EResult.OK) throw new IOException(k.getResult() == EResult.AccessDenied || k.getResult() == EResult.Blocked ? "This Steam account doesn't own the game." : "Steam didn't unlock the download (" + k.getResult() + ")");
            long code = await(content.getManifestRequestCode(d.id, app, d.manifest, "public", null, GlobalScope.INSTANCE), 30);
            if (code == 0) throw new IOException("Steam didn't allow the download. Does this account own the game?");
            DepotManifest m;
            try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(get(servers, "depot/" + d.id + "/manifest/" + Long.toUnsignedString(d.manifest) + "/5/" + Long.toUnsignedString(code))))) { if (z.getNextEntry() == null) throw new IOException("Steam sent an empty file list"); m = DepotManifest.deserialize(new ByteArrayInputStream(Disk.all(z))); }
            if (m.getFilenamesEncrypted() && !m.decryptFilenames(k.getDepotKey())) throw new IOException("Couldn't read Steam's file list");
            for (FileData f : m.getFiles()) {
                String n = f.getFileName().replace('\\', '/');
                if (f.getFlags().contains(EDepotFileFlag.Directory) || f.getLinkTarget() != null && !f.getLinkTarget().isEmpty() || !wanted.test(n)) continue;
                Item i = new Item(); i.f = f; i.depot = d.id; i.key = k.getDepotKey(); i.to = Disk.inside(to, n); items.put(n.toLowerCase(Locale.ROOT), i);
            }
        }
        long total = 0; for (Item i : items.values()) total += i.f.getTotalSize();
        to.mkdirs(); // a missing folder reports no free space
        if (to.getUsableSpace() < total + (50 << 20)) throw new IOException("Not enough free space: the game needs " + (total >> 20) + " MB");
        client.disconnect(); // everything left comes from the content servers
        final long all = total; AtomicLong done = new AtomicLong(); progress.accept(0L, all);
        ExecutorService pool = Executors.newFixedThreadPool(8); ExecutorCompletionService<Void> cs = new ExecutorCompletionService<>(pool);
        try {
            for (Item i : items.values()) cs.submit(() -> { fetch(i, have == null ? null : Disk.inside(have, to.toPath().relativize(i.to.toPath()).toString()), servers, n -> progress.accept(done.addAndGet(n), all)); return null; });
            for (int n = 0; n < items.size(); n++) cs.take().get();
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Cancelled");
        } catch (ExecutionException e) { throw e.getCause() instanceof IOException ? (IOException) e.getCause() : new IOException(e.getCause().toString(), e.getCause());
        } finally { pool.shutdownNow(); try { pool.awaitTermination(40, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
    }
    private void fetch(Item i, File have, List<String> servers, LongConsumer got) throws IOException {
        long size = i.f.getTotalSize();
        if (matches(i.to, i.f)) { got.accept(size); return; }
        Files.createDirectories(i.to.getParentFile().toPath());
        if (have != null && matches(have, i.f)) { Files.copy(have.toPath(), i.to.toPath(), StandardCopyOption.REPLACE_EXISTING); got.accept(size); return; }
        try (RandomAccessFile o = new RandomAccessFile(i.to, "rw")) {
            o.setLength(size);
            for (ChunkData c : i.f.getChunks()) {
                byte[] out = new byte[c.getUncompressedLength()]; IOException last = null; boolean ok = false;
                for (int t = 0; t < 3 && !ok; t++) try { DepotChunk.process(c, get(servers, "depot/" + i.depot + "/chunk/" + hex(c.getChunkID())), out, i.key); ok = true; } catch (InterruptedIOException e) { throw e; } catch (IOException | RuntimeException e) { last = new IOException("A piece of " + i.f.getFileName() + " arrived damaged", e); }
                if (!ok) throw last;
                o.seek(c.getOffset()); o.write(out); got.accept(out.length);
            }
        }
        if (!matches(i.to, i.f)) { i.to.delete(); throw new IOException(i.f.getFileName() + " didn't download correctly. Try again."); }
    }
    private static boolean matches(File f, FileData d) throws IOException {
        if (!f.isFile() || f.length() != d.getTotalSize()) return false;
        if (d.getTotalSize() == 0) return true;
        try (InputStream in = new FileInputStream(f)) { MessageDigest h = MessageDigest.getInstance("SHA-1"); byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) h.update(b, 0, n); return Arrays.equals(h.digest(), d.getFileHash()); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
    }
    private final AtomicInteger next = new AtomicInteger();
    /** Rotates through the servers. Always https: Android blocks plain http. */
    private byte[] get(List<String> servers, String path) throws IOException {
        IOException last = null;
        for (int t = 0; t < 6; t++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled");
            String host = servers.get(Math.floorMod(t == 0 ? next.get() : next.incrementAndGet(), servers.size())); // stay on a server that works
            try (Response r = http.newCall(new Request.Builder().url("https://" + host + "/" + path).build()).execute()) { if (r.isSuccessful()) return r.body().bytes(); last = new IOException("Steam's server answered " + r.code()); }
            catch (IOException e) { last = new IOException("Lost the connection to Steam's servers", e); }
            try { Thread.sleep(300L * t); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("Cancelled"); }
        }
        throw last;
    }
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16)); return s.toString(); }

    /** JavaSteam 1.8.0's own WebSocket connection needs all of ktor. OkHttp is already here. */
    private static class Socket extends Connection {
        private final OkHttpClient http; private final Consumer<Throwable> failed; private volatile WebSocket ws; private volatile InetSocketAddress at;
        Socket(OkHttpClient h, Consumer<Throwable> f) { http = h; failed = f; }
        @Override public void connect(InetSocketAddress to, int timeout) {
            at = to; // Steam lists several ports per host; 443 is on all of them and rarely blocked
            ws = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build().newWebSocket(new Request.Builder().url("https://" + to.getHostString() + "/cmsocket/").build(), new WebSocketListener() {
                @Override public void onOpen(WebSocket w, Response r) { onConnected(); }
                @Override public void onMessage(WebSocket w, okio.ByteString b) { onNetMsgReceived(new NetMsgEventArgs(b.toByteArray(), at)); }
                @Override public void onClosing(WebSocket w, int c, String s) { gone(w, false); }
                @Override public void onFailure(WebSocket w, Throwable t, Response r) { failed.accept(t); gone(w, false); }
            });
        }
        private synchronized void gone(WebSocket w, boolean user) { if (w == null || w != ws) return; ws = null; w.close(1000, null); onDisconnected(user); }
        @Override public void disconnect(boolean user) { gone(ws, user); }
        @Override public void send(byte[] b) { WebSocket w = ws; if (w != null) w.send(okio.ByteString.of(b)); }
        @Override public InetAddress getLocalIP() { return InetAddress.getLoopbackAddress(); }
        @Override public InetSocketAddress getCurrentEndPoint() { return at; }
        @Override public ProtocolTypes getProtocolTypes() { return ProtocolTypes.WEB_SOCKET; }
    }
}
