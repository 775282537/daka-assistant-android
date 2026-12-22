package local.codex.attendanceschedule;

import java.util.HashSet;
import java.util.Set;

/** Requires a visible departure from the old attendance windows before accepting a fresh one. */
final class AttendancePageReload {
    private static final int MAX_OLD_WINDOWS = 3;

    enum Step { WAIT, CLOSE, OPEN, READY, LIMIT }

    /** One exit attempt per identified attendance window, also used immediately before sharing. */
    static final class Exit {
        enum Action { WAIT, LEAVE, WORKBENCH, HOME, STOP }

        final int window;
        private final long started;
        private long visibleSince = -1;
        private long requested = -1;
        private boolean redirected;
        private boolean done;

        Exit(int window, long started) {
            this.window = window;
            this.started = started;
        }

        // Pass -1 for an overlay, a missing root or an unverified window.
        Action poll(long now, int verifiedWindow, boolean home) {
            if (done) return Action.STOP;
            if (home) {
                done = true;
                return Action.HOME;
            }
            if (window < 0 || now < started || now - started >= 6500) {
                done = true;
                return Action.STOP;
            }
            if (verifiedWindow != window) {
                visibleSince = -1;
                return Action.WAIT;
            }
            if (visibleSince < 0) visibleSince = now;
            if (now - visibleSince < 400) return Action.WAIT;
            if (requested < 0) {
                requested = now;
                return Action.LEAVE;
            }
            if (!redirected && now - requested >= 2500) {
                redirected = true;
                return Action.WORKBENCH;
            }
            return Action.WAIT;
        }
    }

    private final Set<Integer> touched = new HashSet<>();
    private boolean opened;
    private boolean closing;
    private int stalledWindow = -1;
    private long stalledSince;
    private int recoveries;

    // Only called for an unidentified foreground DingTalk window. Never touch dialog controls.
    boolean needsHome(int window, long now, boolean webDialog) {
        if (window < 0 || recoveries >= 2) return false;
        if (window != stalledWindow) {
            stalledWindow = window;
            stalledSince = now;
            return false;
        }
        if (now - stalledSince < (webDialog ? 3000 : 6500)) return false;
        recoveries++;
        resetStall();
        return true;
    }

    void resetStall() {
        stalledWindow = -1;
    }

    int recoveries() { return recoveries; }

    void homeRequested() {
        resetStall();
        closing = false;
        opened = false;
    }

    Step next(int windowId, boolean attendance, boolean confirmedOutside) {
        if (touched.contains(windowId)) return Step.WAIT;
        if (opened) return attendance ? Step.READY : Step.WAIT;
        if (attendance) return touched.size() < MAX_OLD_WINDOWS ? Step.CLOSE : Step.LIMIT;
        return waitingForClose() && confirmedOutside ? Step.OPEN : Step.WAIT;
    }

    boolean shouldReopenFrom(int windowId, CharSequence foregroundPackage,
                             String assistantPackage, String launcherPackage) {
        if (!waitingForClose() || foregroundPackage == null) return false;
        String foreground = foregroundPackage.toString();
        boolean knownReturnSurface = foreground.equals(assistantPackage) || foreground.equals(launcherPackage);
        return next(windowId, false, knownReturnSurface) == Step.OPEN;
    }

    void closeIssued(int windowId) {
        touched.add(windowId);
        closing = true;
    }

    boolean waitingForClose() {
        return closing;
    }

    void openIssued() {
        resetStall();
        closing = false;
        opened = true;
    }
}
