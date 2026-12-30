package local.codex.attendanceschedule;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;

/** Separate from the attendance archive, MediaStore, and all share providers. */
final class PopupHistory {
    private static File folder(Context c) { return new File(c.getNoBackupFilesDir(),"popup-history"); }

    private static File[] files(Context c) {
        File[] list = folder(c).listFiles((dir,n) -> n.matches("[0-9]+[TF]\\.jpg"));
        if (list == null) return new File[0];
        Arrays.sort(list, Comparator.comparing(File::getName).reversed());
        return list;
    }

    static void save(Context context, Bitmap frame, boolean test) {
        Context app = context.getApplicationContext();
        int h = frame.getHeight(), w = frame.getWidth();
        Bitmap crop = Bitmap.createBitmap(frame,0,h/16,w,h*7/8);
        Bitmap image = Bitmap.createScaledBitmap(crop,540,Math.max(1,crop.getHeight()*540/w),true);
        if (crop != frame && crop != image) crop.recycle();
        long time = System.currentTimeMillis();
        new Thread(() -> {
            File dir = folder(app);
            File dest = new File(dir,time + (test ? "T.jpg" : "F.jpg"));
            File temp = new File(dir,dest.getName()+".tmp");
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) return;
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    if (!image.compress(Bitmap.CompressFormat.JPEG,85,out)) return;
                }
                if (!temp.renameTo(dest)) return;
                File[] list = files(app);
                for (int i=3; i<list.length; i++) list[i].delete();
                RunLog.step(app,test,"已留存钉钉遮挡画面，可在设置的「弹窗诊断」查看。");
            } catch (IOException ignored) {
                RunLog.step(app,test,"弹窗诊断图保存失败。");
            } finally {
                temp.delete();
                image.recycle();
            }
        }, "popup-history").start();
    }

    static void show(Context c) {
        LinearLayout content = DetailUi.column(c);
        File[] list = files(c);
        DetailUi.add(content,DetailUi.text(c,"仅保留最近 3 张钉钉异常画面，可能包含页面信息。仅供本机排查，不会发送到微信。",14,DetailUi.MUTED,false),0);
        if (list.length == 0) DetailUi.add(content, DetailUi.text(c,"暂无诊断图",16,DetailUi.INK,true),18);
        DateTimeFormatter date = DateTimeFormatter.ofPattern("M月d日 HH:mm:ss").withZone(ScheduleController.ZONE);
        for (File file : list) {
            Bitmap b = BitmapFactory.decodeFile(file.getPath());
            if (b == null) continue;
            String title = date.format(Instant.ofEpochMilli(file.lastModified()))
                    + (file.getName().endsWith("T.jpg") ? " · 测试" : " · 定时");
            DetailUi.add(content,DetailUi.text(c,title,15,DetailUi.INK,true),18);
            ImageView preview = new ImageView(c);
            preview.setAdjustViewBounds(true);
            preview.setContentDescription(title);
            preview.setImageBitmap(b);
            DetailUi.add(content,preview,8);
        }
        if (list.length > 0) DetailUi.add(content,DetailUi.action(c,"清空诊断图",false,() ->
                DetailUi.confirm(c,"清空弹窗诊断图？","仅删除这里的诊断图，保留考勤截图和任务记录。","取消","清空",() -> {
                    for (File file : list) file.delete();
                    show(c);
                })),18);
        DetailUi.sheet(c,"弹窗诊断",content,null,"完成",() -> {});
    }
}
