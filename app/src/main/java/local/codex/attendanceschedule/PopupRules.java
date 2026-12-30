package local.codex.attendanceschedule;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Facts from one DingTalk window. No screen text is persisted. */
final class PopupRules {
    private static final Pattern SKIP = Pattern.compile(
        "(?:跳过(?:广告)?(?:[（(｜|· ]*\\d{1,2}[sS秒]?[）)]?)?|\\d{1,2}[sS秒]?[｜|· ]*跳过)");
    boolean dialog, update, mandatory, sensitive, ad, tour, splash, picture;
    private boolean adControl, later, skip, duv, banner, splashLayout;

    static boolean skip(String s) {
        return s.contains("跳过") && SKIP.matcher(s.replace(" ", "")).matches();
    }

    static boolean later(String s) {
        switch (s) {
            case "暂不升级": case "稍后升级": case "稍后再说": case "以后再说":
            case "稍后更新": case "暂不更新": case "下次再说": case "暂不参与":
            case "稍后再试": case "稍后提醒": case "稍后提醒我": case "下次提醒":
            case "下次再提醒": case "暂不体验": case "以后再试": case "暂不安装":
                return true;
            default: return false;
        }
    }

    static boolean closeId(String id) {
        return id.endsWith("_close") || id.startsWith("close_") || id.equals("close")
            || id.endsWith("_dismiss") || id.endsWith("_cancel") || id.endsWith("_skip");
    }

    void read(String s, String id) {
        if (id.equals("duv_find_new_version") || id.equals("duv_upgrade_content")
                || id.equals("duv_close") || id.equals("duv_negative_button")
                || id.equals("duv_positive_button") || id.equals("duv_imm_install")) duv = update = dialog = true;
        if (id.equals("dlg_banner_viewpager") || id.equals("dlg_banner_dot_layout")) banner = adControl = dialog = true;
        if (id.equals("splash_advertise_pass_text") || id.equals("fl_splash_media_root")
                || id.equals("splash_pass_container")) splashLayout = splash = true;
        if (id.equals("app_upgrade_dialog") || id.equals("update_dialog")) update = dialog = true;
        if (id.startsWith("splash_ad") || id.startsWith("ad_splash") || id.startsWith("ad_popup")
                || id.startsWith("ad_dialog") || id.startsWith("promotion_dialog") || id.equals("ad_close")
                || id.endsWith("_ad_close") || id.equals("close_ad") || id.startsWith("splash_skip")) adControl = true;
        if (s.isEmpty()) return;
        sensitive |= s.contains("安全验证") || s.contains("登录验证") || s.contains("身份验证")
                || s.contains("授权登录") || s.contains("同意授权") || s.contains("确认授权")
                || s.contains("权限申请") || s.contains("申请权限") || s.contains("隐私政策")
                || s.contains("用户协议") || s.contains("验证码") || s.equals("重新登录")
                || s.equals("密码登录") || s.equals("扫码登录") || s.equals("手机号登录");
        mandatory |= s.contains("强制升级") || s.contains("强制更新") || s.contains("必须升级")
                || s.contains("必须更新") || s.contains("升级后才能") || s.contains("更新后才能")
                || s.contains("升级后方可") || s.contains("版本过低") || s.contains("不再支持当前版本");
        update |= s.equals("立即更新") || s.equals("立即升级") || s.equals("马上升级")
                || s.equals("版本升级") || s.equals("版本更新") || s.equals("钉钉升级")
                || s.startsWith("发现新版本") || s.startsWith("发现钉钉新版本")
                || s.startsWith("钉钉有新版本") || s.equals("暂不升级") || s.equals("稍后升级")
                || s.equals("暂不更新") || s.equals("稍后更新");
        tour |= s.equals("新功能介绍") || s.equals("新功能体验") || s.equals("体验新功能")
                || s.equals("新功能上线") || s.equals("立即体验") || s.equals("功能亮点");
        ad |= s.equals("广告") || s.equals("推广") || s.equals("限时活动") || s.equals("立即领取")
                || s.equals("活动推广") || s.equals("限时福利") || s.equals("暂不参与")
                || s.equals("立即参与") || s.equals("关闭广告") || s.equals("跳过广告");
        later |= later(s);
        skip |= skip(s);
    }

    boolean promotion() {
        return adControl || splash || ((dialog || later || skip) && (ad || tour));
    }

    boolean blocks() {
        return update || mandatory || promotion() || dialog;
    }

    boolean permits(String s, String id, boolean corner) {
        if (sensitive || mandatory || id.equals("duv_positive_button") || id.equals("duv_imm_install")
                || id.startsWith("splash_open_detail") || id.startsWith("splash_ad_options")) return false;
        if (duv) return (id.equals("duv_negative_button") && (later(s) || s.equals("取消") || s.equals("Upgrade Later")))
                || (id.equals("duv_close") && closeGlyph(s));
        if (banner && !update) return id.equals("dlg_close") && closeGlyph(s);
        if (splashLayout && !update) return corner && skip(s)
                && (id.equals("splash_advertise_pass_text") || id.equals("splash_pass_container"));
        boolean skipButton = skip(s);
        if (skipButton && corner && !update && !s.equals("跳过")) return true;
        if (!update && !promotion()) return false;
        if (later(s)) return true;
        if (!dialog && !adControl && !splash) return false;
        if (closeId(id) && closeGlyph(s)) return true;
        if (s.equals("关闭") || s.equals("×") || s.equals("✕") || s.equals("✖")
                || s.equals("稍后") || s.equals("暂不")) return true;
        if (update) return s.equals("取消");
        return skipButton || s.equals("关闭广告") || (tour && s.equals("我知道了"));
    }

    private static boolean closeGlyph(String s) {
        return s.isEmpty() || s.equals("关闭") || s.equals("×") || s.equals("✕")
                || s.matches("(?:dingicons_)?[\\uE000-\\uF8FF]");
    }

    boolean allowVisual() {
        return dialog && !duv && !splashLayout && !banner && (promotion() || update || picture);
    }

    static final class Guard {
        private final Set<String> sent = new HashSet<>();
        private String last;
        private long seen, until;
        boolean settling(long now) { return now < until; }
        void reset() { last = null; }
        boolean ready(String key, long now) {
            if (key == null || settling(now) || sent.size() >= 3 || sent.contains(key)) {
                reset();
                return false;
            }
            boolean stable = key.equals(last) && now - seen >= 250 && now - seen <= 2400;
            if (!key.equals(last) || now - seen > 2400) seen = now;
            last = key;
            return stable;
        }
        void issued(String key, long now) {
            sent.add(key);
            until = now + 1200;
            reset();
        }
    }

    static boolean cross(int[] pixels, int width, int height) {
        if (width < 18 || height < 18 || pixels.length != width * height) return false;
        // All four diagonal arms must stand out against both sides, with a consistent polarity.
        int cx = width / 2, cy = height / 2;
        for (int span = Math.min(width,height) / 3; span >= 5; span--) {
            int light = 0, dark = 0;
            for (int i = 0; i < 4; i++) {
                int dx = (i & 1) == 0 ? 1 : -1, dy = (i & 2) == 0 ? 1 : -1;
                for (int j = 0; j < 4; j++) {
                    int d = span * (5 + j) / 8;
                    int x = cx + dx*d, y = cy + dy*d;
                    int axis = gray(pixels[cy*width+x]);
                    int other = gray(pixels[y*width+cx]);
                    int line = gray(pixels[y*width+x]);
                    if (line - Math.max(axis,other) > 65) light++;
                    if (Math.min(axis,other) - line > 65) dark++;
                }
            }
            if (light >= 15 || dark >= 15) return true;
        }
        return false;
    }

    private static int gray(int c) {
        return ((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10;
    }
}
