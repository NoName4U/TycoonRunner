package app.tycoonrunner;

import android.content.Context;
import android.security.keystore.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** The saved Steam sign-in, encrypted with a key that never leaves this device's Android Keystore. Never log it, and never expose it to the game's page. */
final class SteamAccount {
    static {
        // JavaSteam asks for the "BC" provider by name, but Android's own copy has most ciphers removed.
        Security.removeProvider("BC"); Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
    }
    private static final String KEY = "steam";
    private final File file;
    SteamAccount(Context c) { file = new File(c.getFilesDir(), "steam-account"); }

    boolean saved() { return file.isFile(); }
    /** The saved sign-in, or null if there is none or it can't be read any more. */
    Steam.Account load() {
        if (!saved()) return null;
        try {
            byte[] b = Files.readAllBytes(file.toPath()); Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, b, 0, 12));
            String[] s = new String(c.doFinal(b, 12, b.length - 12), StandardCharsets.UTF_8).split("\n", 2); return new Steam.Account(s[0], s[1]);
        } catch (GeneralSecurityException | IOException | RuntimeException e) { forget(); return null; }
    }
    void save(Steam.Account a) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key());
            ByteArrayOutputStream o = new ByteArrayOutputStream(); o.write(c.getIV()); o.write(c.doFinal((a.name + "\n" + a.token).getBytes(StandardCharsets.UTF_8))); Files.write(file.toPath(), o.toByteArray());
        } catch (GeneralSecurityException e) { throw new IOException("Couldn't store the sign-in securely", e); }
    }
    void forget() {
        file.delete();
        try { KeyStore k = KeyStore.getInstance("AndroidKeyStore"); k.load(null); k.deleteEntry(KEY); } catch (GeneralSecurityException | IOException e) { /* the file is gone, which is what matters */ }
    }
    private static Key key() throws GeneralSecurityException, IOException {
        KeyStore k = KeyStore.getInstance("AndroidKeyStore"); k.load(null); Key had = k.getKey(KEY, null); if (had != null) return had;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }
}
