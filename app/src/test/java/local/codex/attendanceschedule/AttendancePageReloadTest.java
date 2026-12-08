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
        System.out.println("Attendance page reload sequence checks passed.");
    }

    private static void assertStep(AttendancePageReload.Step expected, AttendancePageReload.Step actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
