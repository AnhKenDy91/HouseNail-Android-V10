package sk.housenail.manager;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Install-local authenticated encryption. Files in noBackupFilesDir are not backed up. */
final class HNSealedFiles {
    private HNSealedFiles() {}
    static final int MAX_BYTES = 1_100_000;
    private static SecretKey key(String alias, boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key current = store.getKey(alias, null);
        if (current instanceof SecretKey) return (SecretKey) current;
        if (!create) throw new IllegalStateException("Missing local key");
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build());
        return g.generateKey();
    }
    static synchronized void write(File file, String alias, String scope, byte[] plain) throws Exception {
        if (plain.length > MAX_BYTES) throw new IllegalArgumentException("Local data too large");
        File parent = file.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) throw new IllegalStateException("Local storage unavailable");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(alias, true));
        cipher.updateAAD(scope.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new IllegalStateException("Unexpected IV");
        byte[] body = cipher.doFinal(plain);
        byte[] sealed = ByteBuffer.allocate(1 + iv.length + body.length).put((byte)1).put(iv).put(body).array();
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream out = null;
        try {
            out = atomic.startWrite(); out.write(sealed); atomic.finishWrite(out);
        } catch (Exception e) {
            if (out != null) atomic.failWrite(out);
            throw e;
        }
    }
    static synchronized byte[] read(File file, String alias, String scope) throws Exception {
        File backup = new File(file.getPath() + ".bak");
        if (!file.isFile() && !backup.isFile()) return null;
        // AtomicFile.openRead restores a legacy backup before reading. Bound the allocation.
        byte[] data;
        try (java.io.FileInputStream in = new AtomicFile(file).openRead()) {
            data = boundedRead(in);
        }
        return unseal(data, alias, scope);
    }
    private static byte[] boundedRead(java.io.FileInputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (out.size() + n > MAX_BYTES + 29) throw new IllegalStateException("Invalid local record");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
    // A lone interrupted .new must be authenticated and parsed by the journal before restoration.
    static synchronized byte[] readInterrupted(File file, String alias, String scope) throws Exception {
        File candidate = new File(file.getPath() + ".new");
        if (file.exists() || new File(file.getPath() + ".bak").exists() || !candidate.isFile()) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(candidate)) {
            return unseal(boundedRead(in), alias, scope);
        }
    }
    static synchronized void promoteInterrupted(File file, String alias, String scope, byte[] verified) throws Exception {
        byte[] raw = readInterrupted(file, alias, scope);
        if (!java.util.Arrays.equals(raw, verified)) throw new IllegalStateException("Interrupted record changed");
        // Preserve the already authenticated bytes through an atomic rename; never rewrite the sole copy.
        File candidate = new File(file.getPath() + ".new");
        if (!candidate.renameTo(file)) throw new IllegalStateException("Cannot restore interrupted record");
    }
    private static byte[] unseal(byte[] data, String alias, String scope) throws Exception {
        if (data.length < 29 || data.length > MAX_BYTES + 29 || data[0] != 1) throw new IllegalStateException("Invalid local record");
        byte[] iv = java.util.Arrays.copyOfRange(data, 1, 13);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(alias, false), new GCMParameterSpec(128, iv));
        cipher.updateAAD(scope.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(data, 13, data.length - 13);
    }
    static synchronized void erase(File file) { new AtomicFile(file).delete(); }
    static synchronized void destroyKey(String alias) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); store.deleteEntry(alias);
    }
}
