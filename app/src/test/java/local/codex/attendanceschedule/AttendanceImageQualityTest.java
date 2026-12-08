package local.codex.attendanceschedule;

import org.junit.Test;

import java.util.Arrays;

public final class AttendanceImageQualityTest {
    @Test
    public void rejectsBlankAndLoadingScreens() {
        main(new String[0]);
    }

    public static void main(String[] args) {
        int width = AttendanceImageQuality.THUMB_WIDTH;
        int height = AttendanceImageQuality.THUMB_HEIGHT;
        int[] frame = new int[width * height];

        Arrays.fill(frame, 0xff000000);
        check(!AttendanceImageQuality.hasContent(frame), "Reject a black capture");

        Arrays.fill(frame, 0xffefeff4);
        fill(frame, 120, 17, 164, 33, 0xff202530);
        fill(frame, 7, 357, 165, 380, 0xffffffff);
        fill(frame, 23, 361, 32, 371, 0xff202530);
        fill(frame, 79, 361, 87, 371, 0xff202530);
        fill(frame, 137, 361, 145, 371, 0xff202530);
        check(!AttendanceImageQuality.hasContent(frame), "Reject only header and bottom tabs");

        fill(frame, 81, 183, 90, 192, 0xff0069e8);
        check(!AttendanceImageQuality.hasContent(frame), "Reject a loading spinner on the blank page");

        fill(frame, 8, 44, 163, 75, 0xfffcfcfe);
        fill(frame, 19, 50, 37, 69, 0xff574576);
        fill(frame, 44, 55, 86, 61, 0xff263140);
        fill(frame, 8, 83, 163, 114, 0xffe2e5ec);
        fill(frame, 19, 89, 59, 96, 0xff263140);
        fill(frame, 91, 89, 131, 96, 0xff263140);
        fill(frame, 48, 185, 123, 264, 0xff0069e8);
        fill(frame, 66, 215, 105, 224, 0xfffcfcfe);
        check(AttendanceImageQuality.hasContent(frame), "Keep the loaded attendance page");
        System.out.println("Attendance image quality checks passed.");
    }

    private static void fill(int[] frame, int left, int top, int right, int bottom, int color) {
        int width = AttendanceImageQuality.THUMB_WIDTH;
        for (int y = top; y < bottom; y++) {
            Arrays.fill(frame, y * width + left, y * width + right, color);
        }
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
