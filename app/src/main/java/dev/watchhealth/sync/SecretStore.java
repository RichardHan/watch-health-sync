package dev.watchhealth.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Keeps the AI settings on this phone only. The API key is encrypted with an AES key held in the
 * Android Keystore, which never leaves the device; app backup is off in the manifest.
 */
final class SecretStore {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "watch_ai_api_key";
    private static final String CIPHER = "AES/GCM/NoPadding";

    private SecretStore() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("ai", Context.MODE_PRIVATE);
    }

    static boolean hasKey(Context context) { return prefs(context).contains("keyEnc"); }

    static void saveKey(Context context, String secret) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] sealed = cipher.doFinal(secret.trim().getBytes(StandardCharsets.UTF_8));
        String value = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(sealed, Base64.NO_WRAP);
        prefs(context).edit().putString("keyEnc", value).apply();
    }

    /** The saved key, or an empty string when none is saved or it can no longer be decrypted. */
    static String loadKey(Context context) {
        String value = prefs(context).getString("keyEnc", "");
        int split = value.indexOf(':');
        if (split <= 0) return "";
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(value.substring(0, split), Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(value.substring(split + 1), Base64.NO_WRAP)),
                    StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // The Keystore key was reset (for example after clearing credentials): ask for the key again.
            clearKey(context);
            return "";
        }
    }

    static void clearKey(Context context) { prefs(context).edit().remove("keyEnc").apply(); }

    private static SecretKey key() throws GeneralSecurityException {
        try {
            KeyStore store = KeyStore.getInstance(KEYSTORE);
            store.load(null);
            if (store.getKey(ALIAS, null) instanceof SecretKey existing) return existing;
        } catch (java.io.IOException e) {
            throw new GeneralSecurityException(e);
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
