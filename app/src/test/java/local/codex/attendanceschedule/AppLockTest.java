package local.codex.attendanceschedule;

import org.junit.Test;

import android.content.SharedPreferences;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

public final class AppLockTest {
    @Test
    public void checksPinAndRetryLimits() {
        main(new String[0]);
    }

    public static void main(String[] args) {
        Map<String, Object> values = new HashMap<>();
        SharedPreferences preferences = preferences(values);
        AppLock lock = new AppLock(preferences);
        check(!lock.isEnabled() && !lock.savePin("123") && !lock.savePin("１２３４"), "Reject non-PIN values");
        check(lock.savePin("0123") && lock.isEnabled(), "Allow four digits with a leading zero");
        Map<String, Object> firstSecret = new HashMap<>(values);
        check(!values.containsValue("0123"), "PIN must not be stored as plain text");
        check(lock.savePin("0123") && !values.equals(firstSecret), "New salt for each save");
        check(lock.verify("0123") == AppLock.Verification.MATCH, "Correct PIN");
        for (int i = 0; i < 4; i++) {
            check(lock.verify("1234") == AppLock.Verification.WRONG_PIN, "Wrong PIN");
        }
        lock = new AppLock(preferences);
        check(lock.verify("1234") == AppLock.Verification.WAIT && lock.remainingWaitMillis() > 0,
                "Attempts survive reopening");
        check(lock.verify("0123") == AppLock.Verification.WAIT, "Pause verification while waiting");
        values.put("wait_until", System.currentTimeMillis() - 1);
        check(lock.verify("0123") == AppLock.Verification.MATCH, "Can unlock after waiting");
        check(lock.savePin("9876") && lock.verify("0123") == AppLock.Verification.WRONG_PIN,
                "Changing PIN invalidates the old PIN");
        check(lock.verify("9876") == AppLock.Verification.MATCH && lock.disable()
                && !new AppLock(preferences).isEnabled() && values.isEmpty(), "Disable removes stored PIN");
        System.out.println("App lock PIN and retry checks passed.");
    }

    private static void check(boolean result, String description) {
        if (!result) throw new AssertionError(description);
    }

    private static SharedPreferences preferences(Map<String, Object> values) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "contains": return values.containsKey(args[0]);
                        case "getString":
                        case "getLong":
                        case "getInt": return values.getOrDefault(args[0], args[1]);
                        case "edit": return editor(values);
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    private static SharedPreferences.Editor editor(Map<String, Object> values) {
        Map<String, Object> pending = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "putString":
                        case "putInt":
                        case "putLong": pending.put((String) args[0], args[1]); return proxy;
                        case "remove": pending.put((String) args[0], null); return proxy;
                        case "clear": values.clear(); return proxy;
                        case "commit":
                            pending.forEach((key, value) -> {
                                if (value == null) values.remove(key);
                                else values.put(key, value);
                            });
                            return true;
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                });
    }
}
