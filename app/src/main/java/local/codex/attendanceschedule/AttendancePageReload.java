package local.codex.attendanceschedule;

import java.util.HashSet;
import java.util.Set;

/** Requires a visible departure from the old attendance windows before accepting a fresh one. */
final class AttendancePageReload {
    private static final int MAX_OLD_WINDOWS = 3;

    enum Step { WAIT, CLOSE, OPEN, READY, LIMIT }

    private final Set<Integer> touched = new HashSet<>();
    private boolean opened;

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
    }

    boolean waitingForClose() {
        return !opened && !touched.isEmpty();
    }

    void openIssued() {
        opened = true;
    }
}
