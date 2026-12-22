package local.codex.attendanceschedule;

public final class ReliabilityTest {
    @org.junit.Test public void shareAndScheduleRecovery() { main(new String[0]); }

    private static void check(boolean pass, String why) {
        if (!pass) throw new AssertionError(why);
    }

    public static void main(String[] args) {
        long due = 1_800_000_000_000L;
        check(Reliability.preflight(due) == due - 300000, "five minutes before launch");
        check(Reliability.backup(due) == due + 30000, "backup before expiry");
        check(!Reliability.deliver(due, due, due-1), "early");
        check(Reliability.deliver(due, due, due+30000), "backup can replace missing main");
        check(!Reliability.deliver(due, due+86400000, due+30000), "primary already consumed or schedule edited");
        check(!Reliability.deliver(due, due, due+60000), "no late launch");
        check(!Reliability.deliver(0, 0, 1), "no task");

        check(Reliability.waitForPage(4753), "slow contact list");
        check(Reliability.waitForPage(19000), "nineteenth second still eligible");
        check(!Reliability.waitForPage(20000), "bounded stage");
        check(Reliability.canRetry(1,false,40000), "first retry");
        check(Reliability.canRetry(2,false,120000), "second retry");
        check(!Reliability.canRetry(3,false,180000), "no fourth share");
        check(!Reliability.canRetry(1,true,5000), "never retry an uncertain click");
        check(!Reliability.canRetry(1,false,299000), "retry must fit before expiry");
        check(!Reliability.canResume(true, true, true, 1, 20000), "crash after click marker");
        check(!Reliability.canResume(false,true,false,1,1000), "cancelled task");
        check(!Reliability.canResume(true,false,false,1,1000), "stale image");
        check(!Reliability.canResume(true,true,false,1,-1), "rewound clock");
        check(!Reliability.canResume(true,true,false,1,300000), "expired image");
        check(!Reliability.canResume(true,true,false,3,20000), "persisted attempt limit");
        check(Reliability.canResume(true,true,false,1,20000), "fresh pending image");
        check(Reliability.resumeCapture(3000, 40000, 12000, 12, 12, 7, 7), "fresh page restored");
        check(!Reliability.resumeCapture(3000, 40000, 12000, 12, 13, 7, 7), "window changed");
        check(!Reliability.resumeCapture(3000, 40000, 12000, -1, -1, 7, 7), "capture already issued");
        check(!Reliability.resumeCapture(3000, 40000, 12000, 12, 12, 7, 8), "device rebooted");
        check(!Reliability.resumeCapture(3000, 100000, 12000, 12, 12, 7, 7), "expired page");
        check(!Reliability.resumeCapture(3000, 11000, 12000, 12, 12, 7, 7), "rewound clock");
        Reliability.Receipt receipt = new Reliability.Receipt();
        check(!receipt.observe("com.tencent.mm.ui.chatting.ChattingUI"), "unrelated chat");
        check(!receipt.observe("com.tencent.mm.ui.transmit.MsgRetransmitUI"), "transmission alone");
        check(receipt.observe("com.tencent.mm.ui.chatting.ChattingUI"), "post-confirm transition");
        check(Reliability.kept(100, 71) && !Reliability.kept(100, 70), "30 calendar days");
        System.out.println("Reliability checks passed");
    }
}
