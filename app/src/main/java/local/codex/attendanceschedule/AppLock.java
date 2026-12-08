package local.codex.attendanceschedule;

import android.content.SharedPreferences;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class AppLock {
    static final int PIN_LENGTH = 4;
    private static final int MAX_FAILURES = 5;
    private static final long WAIT_MILLIS = 30_000;
    private static final int HASH_ITERATIONS = 120_000;
    private static final String SALT = "salt";
    private static final String HASH = "pin_hash";
    private static final String FAILURES = "failed_attempts";
    private static final String WAIT_UNTIL = "wait_until";

    enum Verification { MATCH, WRONG_PIN, WAIT, UNAVAILABLE }

    private final SharedPreferences preferences;

    AppLock(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    static boolean isPin(String value) {
        if (value.length() != PIN_LENGTH) return false;
        for (int i = 0; i < PIN_LENGTH; i++) {
            char digit = value.charAt(i);
            if (digit < '0' || digit > '9') return false;
        }
        return true;
    }

    boolean isEnabled() {
        return preferences.contains(HASH);
    }

    boolean savePin(String pin) {
        if (!isPin(pin)) return false;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        try {
            byte[] derived = hash(pin, salt);
            try {
                Base64.Encoder encoder = Base64.getEncoder();
                return preferences.edit().putString(SALT, encoder.encodeToString(salt))
                        .putString(HASH, encoder.encodeToString(derived))
                        .remove(FAILURES).remove(WAIT_UNTIL).commit();
            } finally {
                Arrays.fill(derived, (byte) 0);
            }
        } catch (GeneralSecurityException failure) {
            return false;
        }
    }

    boolean disable() {
        return preferences.edit().clear().commit();
    }

    long remainingWaitMillis() {
        long remaining = preferences.getLong(WAIT_UNTIL, 0) - System.currentTimeMillis();
        return Math.max(0, Math.min(WAIT_MILLIS, remaining));
    }

    Verification verify(String pin) {
        if (!isEnabled()) return Verification.UNAVAILABLE;
        if (remainingWaitMillis() > 0) return Verification.WAIT;
        if (!isPin(pin)) return Verification.WRONG_PIN;
        try {
            Base64.Decoder decoder = Base64.getDecoder();
            byte[] salt = decoder.decode(preferences.getString(SALT, ""));
            byte[] expected = decoder.decode(preferences.getString(HASH, ""));
            byte[] actual = hash(pin, salt);
            boolean match;
            try {
                match = MessageDigest.isEqual(expected, actual);
            } finally {
                Arrays.fill(actual, (byte) 0);
                Arrays.fill(expected, (byte) 0);
            }
            if (match) {
                preferences.edit().remove(FAILURES).remove(WAIT_UNTIL).commit();
                return Verification.MATCH;
            }
            int count = preferences.getInt(FAILURES, 0) + 1;
            SharedPreferences.Editor edit = preferences.edit();
            if (count >= MAX_FAILURES) {
                return edit.remove(FAILURES).putLong(WAIT_UNTIL, System.currentTimeMillis() + WAIT_MILLIS).commit()
                        ? Verification.WAIT : Verification.UNAVAILABLE;
            }
            return edit.putInt(FAILURES, count).commit() ? Verification.WRONG_PIN : Verification.UNAVAILABLE;
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            return Verification.UNAVAILABLE;
        }
    }

    private static byte[] hash(String pin, byte[] salt) throws GeneralSecurityException {
        char[] digits = pin.toCharArray();
        PBEKeySpec key = new PBEKeySpec(digits, salt, HASH_ITERATIONS, 256);
        Arrays.fill(digits, '\0');
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } finally {
            key.clearPassword();
        }
    }
}
