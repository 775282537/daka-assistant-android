package local.codex.attendanceschedule;

/** Native tabs first. The optional image match applies only to the calibrated light Workbench. */
final class WorkbenchRoute {
    private int lastWindow = -1, lastTarget = -1;
    private int attempts;
    private long retryAt;

    static String tab(String label) {
        return label.replaceFirst("已选中$", "").trim().replaceFirst("\\s+[0-9]+\\+?$", "");
    }

    boolean stable(int window, int target) {
        boolean same = target >= 0 && lastWindow == window && lastTarget == target;
        lastWindow = window;
        lastTarget = target;
        return same;
    }

    boolean canEnter(long now) {
        return attempts < 2 && now >= retryAt;
    }

    void entered(long now) {
        attempts++;
        retryAt = now + 6500;
        lastTarget = -1;
    }

    // Sampled strokes of the four characters 考勤打卡, 3 px spacing. No user content.
    private static final String[] LABEL = {
        "......#.........................#................#......",
        "......#....##....#..#...#.......#................#......",
        "...#########.....#..#...#.......#..#######.......#####..",
        "......#..##......####.#####..#####....##.........#......",
        ".#############..........#.......#.....##.........#......",
        ".......##.......######..#.......#.....##.........#......",
        ".....##.........#..#.#..........##....##...#############",
        "...##########......#......#...###.....##.........#......",
        ".###.#..........######.#..#..#..#.....##.........###....",
        "....########...........#..#.....#.....##.........#..##..",
        "..........#.....######.#..#.....#.....##.........#...##.",
        "..........#.......#####...#....##.....#..........#......",
        "......#####...........#.##....##....###..........#......"
    };

    // Return the icon centre as a pixel index. Scan the content, never tap a fixed position.
    static int find(int[] pixels, int width, int height) {
        if (width != 1080 || height != 2400 || pixels.length != width * height) return -1;
        int found = -1;
        for (int y = 480; y < 1880; y++) {
            for (int i = y * width + 84, end = (y + 1) * width - 84; i < end; i++) {
                int color = pixels[i];
                if ((color & 0xff0000) > 0x250000 || (color & 255) < 220
                        || !cyan(pixels[i - 58]) || !cyan(pixels[i + 58])
                        || !cyan(pixels[i - 63 * width]) || !cyan(pixels[i + 52 * width])) continue;
                int origin = i + 87 * width - 84;
                if (!matches(pixels, origin, width)) continue;
                if (found >= 0 && (Math.abs(i / width - found / width) > 3
                        || Math.abs(i % width - found % width) > 3)) return -1;
                found = i;
            }
        }
        return found;
    }

    private static boolean cyan(int pixel) {
        int r = pixel >> 16 & 255, g = pixel >> 8 & 255;
        return r >= 185 && r <= 220 && g >= 222 && g <= 248 && (pixel & 255) >= 245;
    }

    private static boolean matches(int[] pixels, int origin, int width) {
        int errors = 0;
        for (String row : LABEL) {
            for (int col = 0; col < row.length(); col++) {
                boolean ink = (pixels[origin + col * 3] >> 8 & 255) < 135;
                if (ink != (row.charAt(col) == '#') && ++errors > 28) return false;
            }
            origin += 3 * width;
        }
        return true;
    }
}
