package local.codex.attendanceschedule;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.Locale;

/** Owns at most one accessible action. Never tap an estimated screen coordinate. */
final class PopupControls implements AutoCloseable {
    private static final String PACKAGE = "com.alibaba.android.rimet";
    final PopupRules rules = new PopupRules();
    private AccessibilityNodeInfo target, label;
    private String text, viewId;
    private final Rect area = new Rect();
    private int priority;
    private boolean ambiguous;
    private int window;
    boolean privateContent;

    private static String value(CharSequence s) { return s == null ? "" : s.toString().trim(); }
    private static String id(AccessibilityNodeInfo n) {
        String name = value(n.getViewIdResourceName());
        return name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }
    private static String title(AccessibilityNodeInfo n) {
        String t = value(n.getText());
        return t.isEmpty() ? value(n.getContentDescription()) : t;
    }
    private static boolean visible(AccessibilityNodeInfo n, int window) {
        return window == n.getWindowId() && n.isVisibleToUser() && TextUtils.equals(n.getPackageName(), PACKAGE);
    }

    void collect(List<AccessibilityNodeInfo> nodes, Rect bounds, int height, boolean web, boolean page) {
        window = nodes.get(0).getWindowId();
        rules.dialog = web || (!page && bounds.top > height * .08 && bounds.height() < height * .8);
        Rect r = new Rect();
        for (AccessibilityNodeInfo n : nodes) {
            if (!visible(n,window)) continue;
            if (n.isEditable() || n.isPassword()) { privateContent = true; continue; }
            String name = id(n);
            String s = title(n);
            String cls = value(n.getClassName());
            if (name.equals("alerttitle") || name.equals("parentpanel") || name.equals("dialog_root")
                    || name.equals("dialog_content") || name.equals("popup_root") || cls.endsWith("Dialog")) {
                rules.dialog = true;
            }
            rules.read(s,name);
            n.getBoundsInScreen(r);
            if (PopupRules.skip(s) && r.centerX() > bounds.centerX() && r.centerY() < height * .19
                    && (!page || !s.equals("跳过")) && r.width() < bounds.width() * .38) rules.splash = true;
            if (cls.endsWith("ImageView") && r.width() > bounds.width() * .5
                    && r.height() > height * .2) rules.picture = true;
        }
        if (!rules.blocks() || rules.sensitive || rules.mandatory || privateContent) return;
        for (AccessibilityNodeInfo n : nodes) {
            if (!visible(n,window) || !n.isEnabled()) continue;
            String name = id(n), s = title(n);
            if (name.equals("close_layout") || name.startsWith("h5_")) continue;
            n.getBoundsInScreen(r);
            if (r.isEmpty() || !bounds.contains(r)) continue;
            boolean corner = r.centerX() > bounds.centerX() && r.centerY() < height * .19;
            boolean icon = s.isEmpty() && (value(n.getClassName()).endsWith("ImageView")
                    || value(n.getClassName()).endsWith("ImageButton"));
            boolean explicit = rules.permits(s,name,corner);
            if (!explicit && !(icon && rules.allowVisual()
                    && (r.centerX() > bounds.left + bounds.width() * .69 && r.centerY() < height * .47
                        || Math.abs(r.centerX() - bounds.centerX()) < bounds.width() * .11 && r.centerY() > height * .58)
                    && r.width() < bounds.width() * .18 && r.height() < height * .11)) continue;
            if (s.isEmpty() && (r.width() > bounds.width() * .27 || r.height() > height * .14)) continue;
            if (s.isEmpty() && n.getChildCount() != 0) continue;
            int rank = !explicit ? 1 : s.isEmpty() ? 2 : PopupRules.later(s) || PopupRules.skip(s)
                    || name.equals("duv_negative_button") ? 4 : 3;
            if (rank < priority) continue;
            AccessibilityNodeInfo action = AccessibilityNodeInfo.obtain(n);
            try {
                for (int level = 0; action != null && level < 3; level++) {
                    Rect box = new Rect();
                    action.getBoundsInScreen(box);
                    if (!visible(action,window) || action.isEditable() || action.isScrollable()
                            || !action.isEnabled() || !bounds.contains(box) || !box.contains(r)
                            || box.width() > bounds.width() * .96 || box.height() > height * .13) break;
                    if (action.isClickable()) {
                        if (rank == priority) {
                            if (!action.equals(target)) ambiguous = true;
                            break;
                        }
                        close();
                        target = AccessibilityNodeInfo.obtain(action);
                        label = AccessibilityNodeInfo.obtain(n);
                        area.set(r);
                        priority = rank;
                        ambiguous = false;
                        text = s;
                        viewId = name;
                        break;
                    }
                    if (s.isEmpty() || action.getChildCount() > 1) break;
                    AccessibilityNodeInfo parent = action.getParent();
                    action.recycle();
                    action = parent;
                }
            } finally { if (action != null) action.recycle(); }
        }
    }

    String key() {
        if (ambiguous || target == null) return null;
        return window + ":" + priority + ":" + (PopupRules.skip(text) ? "skip" : text)
                + ":" + viewId + ":" + area.flattenToString();
    }
    boolean visual() { return priority == 1; }

    boolean matches(Bitmap frame) {
        if (frame == null || !new Rect(0,0,frame.getWidth(),frame.getHeight()).contains(area)) return false;
        int w = area.width(), h = area.height();
        int[] pixels = new int[w*h];
        frame.getPixels(pixels,0,w,area.left,area.top,w,h);
        return PopupRules.cross(pixels,w,h);
    }

    boolean click() {
        if (key() == null || !target.refresh() || !label.refresh() || !visible(target,window)
                || !visible(label,window) || !target.isEnabled() || !target.isClickable()
                || !text.equals(title(label)) || !viewId.equals(id(label))) return false;
        Rect r = new Rect();
        label.getBoundsInScreen(r);
        if (!area.equals(r)) return false;
        target.getBoundsInScreen(r);
        return r.contains(area) && target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    public void close() {
        if (target != null) target.recycle();
        if (label != null) label.recycle();
        target = label = null;
    }
}
