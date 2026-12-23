package app.tycoonrunner;

import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.*;
import in.dragonbra.javasteam.rpc.service.PublishedFile;
import in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages;
import java.io.*;
import java.util.*;
import java.util.regex.*;

/** The game's Steam Workshop. Subscriptions belong to the Steam account, so they match the PC. No Android code. */
final class Workshop {
    static final int POPULAR = 9, NEWEST = 1, TRENDING = 3, SEARCH = 12; // Steam's EPublishedFileQueryType
    /** {@code file} is the zip's name, {@code sha} its SHA-1. */
    static class Item { long id, size; String title, about, preview, file, url, sha; int subscribers; List<Long> needs = new ArrayList<>(); boolean usable() { return url != null; } }
    private static final Pattern HASHED = Pattern.compile("https://[^/]+/ugc/\\d+/([0-9A-Fa-f]{40})/?");
    private final Steam steam; private final PublishedFile files;
    Workshop(Steam s) { steam = s; files = s.client.getHandler(SteamUnifiedMessages.class).createService(PublishedFile.class); }

    List<Item> find(String text, int sort, int page) throws IOException {
        CPublishedFile_QueryFiles_Request.Builder q = CPublishedFile_QueryFiles_Request.newBuilder().setAppid(Steam.GAME).setQueryType(text.isEmpty() ? sort : SEARCH).setPage(page).setNumperpage(20).setReturnDetails(true).setReturnChildren(true).setReturnShortDescription(true);
        if (sort == TRENDING) q.setDays(30); if (!text.isEmpty()) q.setSearchText(text);
        return items(steam.call(files.queryFiles(q.build()), "list the mods").getPublishedfiledetailsList());
    }
    List<Item> details(Collection<Long> ids) throws IOException { return ids.isEmpty() ? new ArrayList<>() : items(steam.call(files.getDetails(CPublishedFile_GetDetails_Request.newBuilder().addAllPublishedfileids(ids).setIncludechildren(true).setShortDescription(true).setAppid(Steam.GAME).build()), "describe the mod").getPublishedfiledetailsList()); }
    /** Everything the signed-in account is subscribed to for this game. Throws rather than returning part of the list. */
    List<Item> subscribed() throws IOException {
        Map<Long, Item> all = new LinkedHashMap<>(); int total = 0;
        for (int page = 1; page == 1 || all.size() < total; page++) {
            CPublishedFile_GetUserFiles_Response.Builder r = steam.call(files.getUserFiles(CPublishedFile_GetUserFiles_Request.newBuilder().setSteamid(steam.me()).setAppid(Steam.GAME).setType("mysubscriptions").setPage(page).setNumperpage(100).setReturnChildren(true).setReturnShortDescription(true).build()), "list your subscriptions");
            total = r.getTotal(); int before = all.size(); for (PublishedFileDetails d : r.getPublishedfiledetailsList()) all.put(d.getPublishedfileid(), item(d));
            if (all.size() == before && all.size() < total) throw new IOException("Steam sent only part of your subscriptions");
        }
        return new ArrayList<>(all.values());
    }
    void subscribe(long id, boolean on) throws IOException {
        if (on) steam.call(files.subscribe(CPublishedFile_Subscribe_Request.newBuilder().setPublishedfileid(id).setListType(1).setAppid(Steam.GAME).setNotifyClient(true).build()), "subscribe");
        else steam.call(files.unsubscribe(CPublishedFile_Unsubscribe_Request.newBuilder().setPublishedfileid(id).setListType(1).setAppid(Steam.GAME).setNotifyClient(true).build()), "unsubscribe");
    }
    /** The mod after everything it needs, directly or not. */
    List<Item> withNeeds(Item i) throws IOException {
        LinkedHashMap<Long, Item> got = new LinkedHashMap<>(); got.put(i.id, i); Set<Long> want = new LinkedHashSet<>(i.needs);
        for (int depth = 0; depth < 5; depth++) { want.removeAll(got.keySet()); if (want.isEmpty()) break; List<Item> more = details(want); want = new LinkedHashSet<>(); for (Item x : more) { got.put(x.id, x); want.addAll(x.needs); } }
        List<Item> out = new ArrayList<>(got.values()); Collections.reverse(out); return out;
    }
    private static List<Item> items(List<PublishedFileDetails> ds) { List<Item> out = new ArrayList<>(); for (PublishedFileDetails d : ds) out.add(item(d)); return out; }
    private static Item item(PublishedFileDetails d) {
        Item i = new Item(); i.id = d.getPublishedfileid(); i.title = d.getTitle().isEmpty() ? "Mod " + i.id : d.getTitle(); i.about = d.getShortDescription().replaceAll("[-=_*~#]{3,}", " ").replaceAll("\\s+", " ").trim(); i.size = d.getFileSize(); i.subscribers = d.getSubscriptions();
        i.preview = d.getPreviewUrl().startsWith("https://") ? d.getPreviewUrl() : null; for (PublishedFileDetails.Child c : d.getChildrenList()) i.needs.add(c.getPublishedfileid());
        i.file = d.getFilename().substring(d.getFilename().replace('\\', '/').lastIndexOf('/') + 1); Matcher m = HASHED.matcher(d.getFileUrl());
        if (d.getConsumerAppid() == Steam.GAME && i.file.toLowerCase(Locale.ROOT).endsWith(".zip") && m.matches()) { i.url = d.getFileUrl(); i.sha = m.group(1).toLowerCase(Locale.ROOT); }
        return i;
    }
}
