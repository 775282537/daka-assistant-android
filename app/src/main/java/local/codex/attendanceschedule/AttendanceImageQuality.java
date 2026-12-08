package local.codex.attendanceschedule;

final class AttendanceImageQuality {
    static final int THUMB_WIDTH = 171;
    static final int THUMB_HEIGHT = 380;

    private AttendanceImageQuality() {}

    static boolean hasContent(int[] pixels) {
        int detailSamples = 0;
        int detailRows = 0;
        // Exclude the status bar, DingTalk header, and bottom tabs, which are visible on its loading screen.
        for (int y = 38; y < 350; y += 3) {
            int row = y * THUMB_WIDTH;
            int rowSamples = 0;
            for (int x = 12; x < THUMB_WIDTH - 12; x += 3) {
                int pixel = pixels[row + x];
                if (differs(pixel, pixels[row + x + 2]) || differs(pixel, pixels[row + x + THUMB_WIDTH * 2])) {
                    rowSamples++;
                }
            }
            if (rowSamples > 0) detailRows++;
            detailSamples += rowSamples;
            if (detailRows >= 8 && detailSamples >= 45) return true;
        }
        return false;
    }

    private static boolean differs(int first, int second) {
        return Math.abs((first >> 16 & 255) - (second >> 16 & 255)) >= 32
                || Math.abs((first >> 8 & 255) - (second >> 8 & 255)) >= 32
                || Math.abs((first & 255) - (second & 255)) >= 32;
    }
}
