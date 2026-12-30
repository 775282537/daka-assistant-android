package local.codex.attendanceschedule;

public final class PopupRulesTest {
    @org.junit.Test public void popupChecks() { main(new String[0]); }
    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    static PopupRules screen(boolean dialog, String... labels) {
        PopupRules r = new PopupRules();
        r.dialog = dialog;
        for (String label : labels) r.read(label, "");
        return r;
    }

    public static void main(String[] args) {
        PopupRules update = screen(true, "发现钉钉新版本", "立即更新", "暂不升级");
        check(update.blocks() && update.permits("暂不升级", "", false), "optional upgrade");
        check(!update.permits("立即更新", "btn_close", false), "no positive action");
        check(!update.permits("我知道了", "", false), "ambiguous update button");
        PopupRules duv = screen(false);
        duv.read("发现版本 9.x","duv_find_new_version");
        check(duv.blocks() && duv.permits("暂不升级","duv_negative_button",false), "DingTalk version dialog");
        check(duv.permits("dingicons_\uf246","duv_close",false), "DingTalk close font");
        check(!duv.permits("暂不升级","duv_positive_button",false), "positive button is forbidden");
        check(!duv.permits("立即升级","duv_negative_button",false), "conflicting text");
        check(!duv.permits("取消","other_button",false), "ignore buttons behind update");
        duv.read("必须更新","duv_upgrade_content");
        check(!duv.permits("暂不升级","duv_negative_button",false), "forced update overrides known id");
        PopupRules splash = screen(false);
        splash.read("","fl_splash_media_root");
        check(splash.blocks() && splash.permits("跳过 | 3s","splash_advertise_pass_text",true), "real skip label");
        check(!splash.permits("跳过","splash_open_detail_text",true), "no ad details");
        check(!splash.permits("5","splash_advertise_pass_text",true), "not yet skippable");
        PopupRules download = screen(false);
        download.read("","download_close");
        check(!download.blocks(),"unrelated suffix is not ad_close");
        PopupRules banner = screen(false);
        banner.read("","dlg_banner_viewpager");
        check(banner.permits("\ue7a0","dlg_close",false),"banner close icon");
        check(!banner.permits("立即体验","dlg_close",false),"not a banner close icon");
        check(screen(false,"立即升级","以后再说").permits("以后再说","",false), "inline version card");
        check(!screen(false,"立即升级").permits("取消","",false), "no unscoped cancel");
        check(!screen(true,"发现新版本","请升级后才能继续使用").permits("稍后","",false), "mandatory");
        check(!screen(true,"立即更新","身份验证").permits("取消","",false), "verification wins");
        check(!screen(true,"权限申请","广告").permits("关闭","",false), "permissions");
        check(!screen(false,"广告","关闭").blocks(), "ordinary content");
        check(!screen(true,"确认删除").permits("取消","",false), "unrelated dialog");
        check(!screen(true,"广告").permits("立即领取","ad_close",false), "misleading id");
        check(screen(true,"新功能介绍").permits("我知道了","",false), "tour");
        check(screen(true,"限时活动").permits("","iv_close",false), "close id");
        check(screen(true,"广告").permits("×","",false), "close glyph");
        check(screen(false,"跳过 3s").permits("跳过 3s","",true), "splash countdown");
        check(!screen(false,"跳过").permits("跳过","",false), "ordinary skip");
        check(!screen(true,"广告").permits("跳过并领取","",true), "no prefix matches");
        PopupRules ad = screen(false);
        ad.read("", "splash_ad_close");
        check(ad.blocks() && ad.permits("", "splash_ad_close",true), "ad id");
        PopupRules.Guard guard = new PopupRules.Guard();
        check(!guard.ready("A",100) && !guard.ready("B",550), "changing targets");
        check(guard.ready("B",1000), "two observations");
        guard.issued("B",1000);
        check(!guard.ready("B",3000) && !guard.ready("B",4000), "no repeat click");
        check(!guard.ready("C",4100) && guard.ready("C",4600), "next dialog");
        guard.issued("C",4600);
        guard.issued("D",6100);
        check(!guard.ready("E",9000) && !guard.ready("E",9600), "bounded attempts");
        int[] icon = new int[64 * 64];
        for (int y=0; y<64; y++) for (int x=0; x<64; x++) {
            icon[y*64+x] = Math.abs(x-y)<3 ? 0xffffff : 0x222222;
        }
        check(!PopupRules.cross(icon,64,64), "slash is not close");
        for (int y=0; y<64; y++) for (int x=0; x<64; x++)
            if (Math.abs(x+y-63)<3) icon[y*64+x]=0xffffff;
        check(PopupRules.cross(icon,64,64), "cross");
        java.util.Arrays.fill(icon,0xffffff);
        check(!PopupRules.cross(icon,64,64), "blank");
        System.out.println("PopupRulesTest passed");
    }
}
