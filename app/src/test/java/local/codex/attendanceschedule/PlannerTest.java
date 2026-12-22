package local.codex.attendanceschedule;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

public final class PlannerTest {
    @org.junit.Test public void planAndArchiveRules() { main(new String[0]); }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] args) {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDate day = LocalDate.of(2026,12,14);
        long now = ScheduleTimes.at(day, 400, zone);
        Map<String,Integer> skip = new HashMap<>();
        Planner.mark(skip, day, day, 2, true);
        check(!Planner.skip(skip, day, true) && Planner.skip(skip,day,false), "evening only");
        long earlier = ScheduleTimes.next(now, d -> 1059, d -> !Planner.skip(skip, d,false), zone, 0);
        check(earlier == ScheduleTimes.at(day.plusDays(1),1059,zone), "resumes next day");
        Planner.mark(skip,day,day.plusDays(2),1,true);
        check(Planner.skip(skip,day,true) && Planner.skip(skip,day,false), "union");
        check(!Planner.skip(skip,day.plusDays(1),false), "slot independent");
        Planner.mark(skip,day,day,2,false);
        check(Planner.skip(skip,day,true) && !Planner.skip(skip,day,false), "cancel one");
        check(ScheduleTimes.next(now, d -> 1059, d -> !Planner.skip(skip,d,false),zone,0)
                == ScheduleTimes.at(day,1059,zone), "original schedule restored");
        Planner.mark(skip,day,day.plusDays(25),3,true);
        check(Planner.skip(skip,LocalDate.of(2027,1,8),false), "inclusive across year");
        check(!Planner.skip(skip,LocalDate.of(2027,1,9),true), "expires");
        check(!Planner.expired(0,100,1) && !Planner.expired(7,100,94)
            && Planner.expired(7,100,93) && !Planner.expired(30,100,101), "retention boundaries");
        check(!Planner.validId("../A123.jpg") && Planner.validId("A1797241080000")
            && !Planner.validId("A1797241080000/1"), "archive paths");
        check(Planner.day("DONE","SAVED").equals("完成"), "successful capture with share off");
        check(Planner.day("ERROR","DONE").equals("异常"), "partial");
        check(Planner.day("ERROR","ERROR").equals("失败"), "failed day");
        check(Planner.day("VERIFY","DONE").equals("待核对"), "no delivery inference");
        check(Planner.day("SKIP","SKIP").equals("跳过"), "skip both");
        check(Planner.day("DONE","NONE").equals("部分"), "not completed");
        check(Planner.day("NONE","NONE").equals("无记录"), "never invent earlier results");
        check(Planner.layout(1080,2400,480,1f,false), "device baseline");
        check(!Planner.layout(1080,2400,480,1.15f,false) && !Planner.layout(1080,2400,480,1,true)
            && !Planner.layout(1080,2400,420,1,false) && !Planner.layout(2400,1080,480,1,false), "layout changes");
        check(Planner.bound("P1797241080000","P1797241080000",true,"abc","abc"),"exactly matching task");
        check(!Planner.bound("T1797241080000","T1797241080000",true,"abc","abc"),"test cannot resume as formal");
        check(!Planner.bound("P1797241080000","P1797241080001",true,"abc","abc"),"different run same image");
        check(!Planner.bound("P1797241080000","P1797241080000",true,"abc","def"),"image changed");
        check(!Planner.bound("","",false,"",""),"missing binding");
        System.out.println("Planner and archive checks passed");
    }
}
