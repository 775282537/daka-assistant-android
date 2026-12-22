package local.codex.attendanceschedule;

final class Reliability {
    static final long EXPIRE_MS = 300_000;
    static final long RETRY_MS = 15_000;
    static final long POLL_MS = 1_000;
    private Reliability() {}

    static long preflight(long due) { return due - 300_000; }
    static long backup(long due) { return due + 30_000; }

    static boolean deliver(long due, long expected, long now) {
        return due > 0 && expected == due && now >= due && now - due < 60_000;
    }

    static boolean waitForPage(long elapsed) { return elapsed >= 0 && elapsed < 20_000; }

    static boolean canRetry(int round, boolean submitted, long age) {
        return age >= 0 && age + RETRY_MS < EXPIRE_MS
                && canResume(true, true, submitted, round, age);
    }

    static boolean canResume(boolean enabled, boolean sameImage, boolean submitted, int round, long age) {
        return enabled && sameImage && !submitted && round >= 0 && round < 3
                && age >= 0 && age < EXPIRE_MS;
    }

    static boolean resumeCapture(long start, long now, long ready, int original, int current,
                                 int previousBoot, int boot) {
        return original >= 0 && current == original && previousBoot >= 0 && previousBoot == boot
                && start > 0 && ready >= start && now >= ready && now - start < 95_000;
    }

    static boolean kept(long today, long day) {
        return day <= today && day > today - 30;
    }

    // Only observed after dispatching the final gesture. This is not a delivery receipt.
    static final class Receipt {
        private boolean retransmit;
        boolean observe(String name) {
            if ("com.tencent.mm.ui.transmit.MsgRetransmitUI".equals(name)) retransmit = true;
            if ("com.tencent.mm.ui.mvvm.MvvmContactListUI".equals(name)
                    || "com.tencent.mm.ui.tools.ShareImgUI".equals(name)) retransmit = false;
            return retransmit && "com.tencent.mm.ui.chatting.ChattingUI".equals(name);
        }
    }
}
