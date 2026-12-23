package app.tycoonrunner;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.Enums.ECloudStoragePersistState;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.*;
import in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.ZipInputStream;
import okhttp3.*;

/** The game's files in the signed-in account's Steam Cloud. No Android code. */
final class SteamCloud implements Cloud.Remote {
    private final Steam steam; private final in.dragonbra.javasteam.rpc.service.Cloud cloud; private final String device; private final int app;
    SteamCloud(Steam s, int app, String device) { steam = s; this.app = app; this.device = device; cloud = s.client.getHandler(SteamUnifiedMessages.class).createService(in.dragonbra.javasteam.rpc.service.Cloud.class); }

    @Override public Map<String, String> list() throws IOException {
        CCloud_GetAppFileChangelist_Response.Builder r = steam.call(cloud.getAppFileChangelist(CCloud_GetAppFileChangelist_Request.newBuilder().setAppid(app).setSyncedChangeNumber(0).build()), "list your cloud saves");
        if (r.getIsOnlyDelta()) throw new IOException("Steam sent only part of your cloud saves");
        Map<String, String> out = new TreeMap<>(); int files = 0;
        for (CCloud_AppFileInfo f : r.getFilesList()) {
            if (f.getPersistState() != ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted) continue; files++;
            String prefix = f.hasPathPrefixIndex() && f.getPathPrefixIndex() >= 0 && f.getPathPrefixIndex() < r.getPathPrefixesCount() ? r.getPathPrefixes(f.getPathPrefixIndex()) : "";
            if (prefix.isEmpty()) out.put(f.getFileName(), Steam.hex(f.getShaFile().toByteArray()));
        }
        // Mistaking a full cloud for an empty one could overwrite it.
        if (files > 0 && out.keySet().stream().noneMatch(n -> n.equals("general"))) throw new IOException("Your cloud saves aren't stored the way this app expects, so they were left alone");
        return out;
    }
    @Override public byte[] get(String name) throws IOException {
        CCloud_ClientFileDownload_Response.Builder d = steam.call(cloud.clientFileDownload(CCloud_ClientFileDownload_Request.newBuilder().setAppid(app).setFilename(name).setRealm(1).build()), "send a cloud save");
        Request.Builder q = new Request.Builder().url("https://" + d.getUrlHost() + d.getUrlPath()); for (CCloud_ClientFileDownload_Response.HTTPHeaders h : d.getRequestHeadersList()) q.header(h.getName(), h.getValue());
        byte[] b; try (Response r = steam.http.newCall(q.build()).execute()) { if (!r.isSuccessful()) throw new IOException("Steam's cloud answered " + r.code()); b = r.body().bytes(); }
        if (d.getRawFileSize() != d.getFileSize()) try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b))) { if (z.getNextEntry() == null) throw new IOException("Couldn't unpack a cloud save"); b = Disk.all(z); } // PCs store large saves zipped
        return b;
    }
    @Override public void put(Map<String, byte[]> files, Consumer<String> stored) throws IOException {
        long batch = steam.call(cloud.beginAppUploadBatch(CCloud_BeginAppUploadBatch_Request.newBuilder().setAppid(app).setMachineName(device).addAllFilesToUpload(files.keySet()).setClientId(device.hashCode() & 0xffffffffL).build()), "start the upload").getBatchId();
        boolean ok = false;
        try { for (Map.Entry<String, byte[]> e : files.entrySet()) { send(e.getKey(), e.getValue(), batch); stored.accept(e.getKey()); } ok = true; }
        finally { try { steam.call(cloud.completeAppUploadBatchBlocking(CCloud_CompleteAppUploadBatch_Request.newBuilder().setAppid(app).setBatchId(batch).setBatchEresult((ok ? EResult.OK : EResult.Fail).code()).build()), "finish the upload"); } catch (IOException e) { if (ok) throw e; } }
    }
    private void send(String name, byte[] b, long batch) throws IOException {
        com.google.protobuf.ByteString sha = com.google.protobuf.ByteString.fromHex(Cloud.sha(b));
        CCloud_ClientBeginFileUpload_Request.Builder q = CCloud_ClientBeginFileUpload_Request.newBuilder().setAppid(app).setFileSize(b.length).setRawFileSize(b.length).setFileSha(sha).setTimeStamp(System.currentTimeMillis() / 1000).setFilename(name).setPlatformsToSync(-1).setCanEncrypt(false).setIsSharedFile(false).setUploadBatchId(batch);
        if (steam.client.getCellID() != null) q.setCellId(steam.client.getCellID());
        CCloud_ClientBeginFileUpload_Response.Builder up = steam.call(cloud.clientBeginFileUpload(q.build()), "accept a save");
        if (up.getEncryptFile() || up.getBlockRequestsCount() == 0) throw new IOException("Steam asked for an upload this app doesn't support");
        boolean sent = false;
        try {
            for (ClientCloudFileUploadBlockDetails k : up.getBlockRequestsList()) {
                Request.Builder r = new Request.Builder().url("https://" + k.getUrlHost() + k.getUrlPath()); String type = null;
                for (ClientCloudFileUploadBlockDetails.HTTPHeaders h : k.getRequestHeadersList()) if (h.getName().equalsIgnoreCase("Content-Type")) type = h.getValue(); else if (!h.getName().equalsIgnoreCase("Content-Length")) r.header(h.getName(), h.getValue());
                byte[] part = k.getExplicitBodyData().isEmpty() ? Arrays.copyOfRange(b, (int) k.getBlockOffset(), (int) k.getBlockOffset() + (k.getBlockLength() == 0 ? b.length - (int) k.getBlockOffset() : k.getBlockLength())) : k.getExplicitBodyData().toByteArray();
                r.method(k.getHttpMethod() == 3 ? "POST" : "PUT", RequestBody.create(part, type == null ? null : MediaType.parse(type))); // Steam's EHTTPMethod: 3 is POST, 4 is PUT
                try (Response a = steam.http.newCall(r.build()).execute()) { if (!a.isSuccessful()) throw new IOException("Steam's cloud answered " + a.code()); }
            }
            sent = true;
        } finally {
            CCloud_ClientCommitFileUpload_Request c = CCloud_ClientCommitFileUpload_Request.newBuilder().setTransferSucceeded(sent).setAppid(app).setFileSha(sha).setFilename(name).build();
            if (sent) { if (!steam.call(cloud.clientCommitFileUpload(c), "store a save").getFileCommitted()) throw new IOException("Steam didn't store a save"); }
            else try { steam.call(cloud.clientCommitFileUpload(c), "cancel the upload"); } catch (IOException e) { /* the first error matters more */ }
        }
    }
}
