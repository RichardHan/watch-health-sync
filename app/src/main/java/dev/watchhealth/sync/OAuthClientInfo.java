package dev.watchhealth.sync;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Package name and signing-certificate SHA-1 that an Android OAuth client must match. */
final class OAuthClientInfo {
    private OAuthClientInfo() {}

    static String sha1(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            android.content.pm.SigningInfo signing = info.signingInfo;
            if (signing == null) return "";
            Signature[] signatures = signing.hasMultipleSigners()
                    ? signing.getApkContentsSigners() : signing.getSigningCertificateHistory();
            if (signatures == null || signatures.length == 0) return "";
            // The current signer is the last entry of the rotation history.
            return fingerprint(signatures[signatures.length - 1].toByteArray());
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return "";
        }
    }

    /** SHA-1 of a DER certificate as upper-case hex pairs joined by colons, as keytool prints it. */
    static String fingerprint(byte[] certificate) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(certificate);
            StringBuilder out = new StringBuilder(digest.length * 3);
            for (byte b : digest) {
                if (out.length() > 0) out.append(':');
                out.append(String.format("%02X", b & 0xff));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }

    static String setupText(Context context) {
        String sha1 = sha1(context);
        return "Google Cloud Android OAuth client must match this installed APK:\n"
                + "Package: " + context.getPackageName() + "\n"
                + "SHA-1: " + (sha1.isEmpty() ? "unavailable" : sha1);
    }
}
