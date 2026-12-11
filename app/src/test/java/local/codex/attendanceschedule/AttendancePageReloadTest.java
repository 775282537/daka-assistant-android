package local.codex.attendanceschedule;

import org.junit.Test;

public final class AttendancePageReloadTest {
    @Test
    public void waitsForNewAttendanceWindow() {
        main(new String[0]);
    }

    public static void main(String[] args) {
        AttendancePageReload reload = new AttendancePageReload();
        assertStep(AttendancePageReload.Step.WAIT, reload.next(1, false, true));
        assertStep(AttendancePageReload.Step.CLOSE, reload.next(10, true, false));
        reload.closeIssued(10);

        assertStep(AttendancePageReload.Step.WAIT, reload.next(10, true, false));
        assertStep(AttendancePageReload.Step.WAIT, reload.next(10, false, true));
        assertStep(AttendancePageReload.Step.WAIT, reload.next(11, false, false));
        assertStep(AttendancePageReload.Step.CLOSE, reload.next(11, true, false));
        reload.closeIssued(11);

        assertStep(AttendancePageReload.Step.OPEN, reload.next(2, false, true));
        reload.openIssued();
        assertStep(AttendancePageReload.Step.WAIT, reload.next(10, true, false));
        assertStep(AttendancePageReload.Step.WAIT, reload.next(11, true, false));
        assertStep(AttendancePageReload.Step.WAIT, reload.next(12, false, false));
        assertStep(AttendancePageReload.Step.READY, reload.next(12, true, false));

        reload = new AttendancePageReload();
        for (int attempt = 0; attempt < 3; attempt++) {
            assertStep(AttendancePageReload.Step.CLOSE, reload.next(attempt, true, false));
            reload.closeIssued(attempt);
        }
        assertStep(AttendancePageReload.Step.LIMIT, reload.next(6, true, false));

        String assistant = "local.codex.attendanceschedule";
        String launcher = "com.huawei.android.launcher";
        reload = new AttendancePageReload();
        check(!reload.shouldReopenFrom(1, launcher, assistant, launcher),
                "Do not reopen from the home screen before closing an old attendance page");
        reload.closeIssued(10);
        check(!reload.shouldReopenFrom(10, launcher, assistant, launcher),
                "Wait for the old window to leave even when the return surface is recognized");
        check(!reload.shouldReopenFrom(11, "com.tencent.mm", assistant, launcher),
                "Do not interrupt an unrelated foreground app");
        check(!reload.shouldReopenFrom(11, null, assistant, launcher),
                "Ignore windows whose package is unavailable");
        check(reload.shouldReopenFrom(12, assistant, assistant, launcher),
                "Continue recovering when returned to the assistant");
        check(reload.shouldReopenFrom(13, launcher, assistant, launcher),
                "Reopen the attendance page when the close action returned to the home screen");
        reload.openIssued();
        check(!reload.shouldReopenFrom(13, launcher, assistant, launcher),
                "Recover at most once from the home screen");
        assertStep(AttendancePageReload.Step.READY, reload.next(14, true, false));
        System.out.println("Attendance page reload sequence checks passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void assertStep(AttendancePageReload.Step expected, AttendancePageReload.Step actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
