package local.codex.attendanceschedule;

public final class AttendancePageReloadTest {
    @org.junit.Test
    public void checksRegressions() {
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
        check("工作台".equals(WorkbenchRoute.tab("工作台已选中")), "Selected workbench");
        check("消息".equals(WorkbenchRoute.tab("消息 131")), "Unread count");
        check("消息".equals(WorkbenchRoute.tab("消息 99+")), "Capped count");
        check(!"工作台".equals(WorkbenchRoute.tab("工作台设置")), "Reject partial label");
        WorkbenchRoute route = new WorkbenchRoute();
        check(!route.stable(7, 1300) && !route.stable(8, 1300), "Reject different windows");
        check(!route.stable(8, -1) && !route.stable(8, 1300), "Missing tile breaks continuity");
        check(!route.stable(8, 1500) && route.stable(8, 1500), "Require two identical targets");
        check(route.canEnter(1000), "First entry");
        route.entered(1000);
        check(!route.canEnter(1600) && route.canEnter(9000), "Wait for navigation before retry");
        route.entered(9000);
        check(!route.canEnter(20000), "Bound retries");
        check(WorkbenchRoute.find(new int[1080 * 2400],1080,2400) == -1, "Reject blank screen");
        check(WorkbenchRoute.find(new int[0],2400,1080) == -1, "Reject wrong orientation");
        // 15 Dec: the same old mini-app was covered by a DingTalk web dialog.
        reload = new AttendancePageReload();
        assertStep(AttendancePageReload.Step.CLOSE, reload.next(44, true, false));
        check(!reload.needsHome(45, 1000, true), "Do not act on a transient window");
        check(reload.needsHome(45, 4100, true), "Recover from a persistent dialog before timeout");
        reload.homeRequested();
        assertStep(AttendancePageReload.Step.CLOSE, reload.next(44, true, false));
        reload.closeIssued(44);
        assertStep(AttendancePageReload.Step.OPEN, reload.next(2, false, true));
        reload.homeRequested();
        assertStep(AttendancePageReload.Step.WAIT, reload.next(2, false, true));
        assertStep(AttendancePageReload.Step.CLOSE, reload.next(46, true, false));
        reload.openIssued();
        assertStep(AttendancePageReload.Step.WAIT, reload.next(44, true, false));
        assertStep(AttendancePageReload.Step.READY, reload.next(47, true, false));
        check(!reload.needsHome(48, 8000, false), "Unknown window starts grace period");
        check(!reload.needsHome(49, 15000, false), "Different window starts its own grace period");
        check(reload.needsHome(49, 22000, false), "Fallback if dialog event was missed");
        reload.homeRequested();
        check(!reload.needsHome(50, 24000, true) && !reload.needsHome(50, 29000, true), "Bound recovery");
        reload = new AttendancePageReload();
        reload.closeIssued(100);
        reload.homeRequested();
        check(!reload.shouldReopenFrom(101,launcher,assistant,launcher), "No relaunch loop on slow desktop");
        assertStep(AttendancePageReload.Step.CLOSE, reload.next(102, true, false));
        oldPageAndShareCleanup();
        System.out.println("Attendance page reload sequence checks passed.");
    }

    private static void oldPageAndShareCleanup() {
        // Dec 17: resuming the exact morning attendance window must never supply the PM image.
        AttendancePageReload cycle = new AttendancePageReload();
        int morning = 44;
        assertStep(AttendancePageReload.Step.CLOSE, cycle.next(morning, true, false));
        AttendancePageReload.Exit exit = new AttendancePageReload.Exit(morning, 1000);
        check(exit.poll(1000, morning, false) == AttendancePageReload.Exit.Action.WAIT, "first sighting");
        check(exit.poll(1500, morning, false) == AttendancePageReload.Exit.Action.LEAVE, "exit stable old page");
        cycle.closeIssued(morning);
        assertStep(AttendancePageReload.Step.WAIT, cycle.next(morning, true, false));
        check(exit.poll(2100, morning, false) == AttendancePageReload.Exit.Action.WAIT, "no repeat back");
        check(exit.poll(4200, morning, false) == AttendancePageReload.Exit.Action.WORKBENCH, "recover ignored exit");
        cycle.homeRequested();
        assertStep(AttendancePageReload.Step.WAIT, cycle.next(morning, true, false));
        check(exit.poll(4800, 2, true) == AttendancePageReload.Exit.Action.HOME, "verified return");
        cycle.openIssued();
        assertStep(AttendancePageReload.Step.WAIT, cycle.next(morning, true, false));
        assertStep(AttendancePageReload.Step.READY, cycle.next(64, true, false));
        check(exit.poll(5300, morning, false) == AttendancePageReload.Exit.Action.STOP, "no late back");

        // An overlay on top of an otherwise valid page interrupts the two observations.
        exit = new AttendancePageReload.Exit(64, 0);
        exit.poll(500, 64, false);
        check(exit.poll(1000, -1, false) == AttendancePageReload.Exit.Action.WAIT, "unknown root");
        check(exit.poll(1500, 64, false) == AttendancePageReload.Exit.Action.WAIT, "fresh pair required");
        check(exit.poll(2000, 64, false) == AttendancePageReload.Exit.Action.LEAVE, "after preview exits");
        check(exit.poll(3000, 65, false) == AttendancePageReload.Exit.Action.WAIT, "never back in a different window");
        check(exit.poll(4800, 65, false) == AttendancePageReload.Exit.Action.WAIT, "never redirect different window");
        check(exit.poll(6800, 64, false) == AttendancePageReload.Exit.Action.STOP, "cleanup is bounded");
        exit = new AttendancePageReload.Exit(64, 1000);
        exit.poll(1100, 64, false);
        check(exit.poll(1600, 2, true) == AttendancePageReload.Exit.Action.HOME, "natural exit wins over back");
        exit = new AttendancePageReload.Exit(64, 1000);
        exit.poll(1600, 64, false);
        exit.poll(2100, 64, false);
        exit.poll(4900, 64, false);
        check(exit.poll(5500, 64, false) == AttendancePageReload.Exit.Action.WAIT, "one workbench fallback only");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void assertStep(AttendancePageReload.Step expected, AttendancePageReload.Step actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
