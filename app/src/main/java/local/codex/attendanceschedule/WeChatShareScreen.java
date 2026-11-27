package local.codex.attendanceschedule;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Point;

import java.io.IOException;
import java.io.InputStream;

/** Matches the observed Huawei share UI and the configured recipient on this phone. */
final class WeChatShareScreen {
    private static final int WIDTH = 1080;
    private static final int HEIGHT = 2400;

    enum Stage { CLONE, CONTACT, CONFIRM }

    private final Pattern chooserTitle;
    private final Pattern cloneBadge;
    private final Pattern contactsTitle;
    private final Pattern contactName;
    private final Pattern confirmName;
    private final Pattern cancel;
    private final Pattern send;
    private final Pattern emptyMessage;

    WeChatShareScreen(AssetManager assets) throws IOException {
        chooserTitle = read(assets, "chooser-title", false);
        cloneBadge = read(assets, "clone-badge", true);
        contactsTitle = read(assets, "contacts-title", false);
        contactName = read(assets, "contact-name", false);
        confirmName = read(assets, "confirm-name", false);
        cancel = read(assets, "cancel", false);
        send = read(assets, "send", true);
        emptyMessage = read(assets, "empty-message", true);
    }

    Point find(Stage stage, Bitmap screenshot, Bitmap original) {
        if (screenshot.getWidth() != WIDTH || screenshot.getHeight() != HEIGHT) return null;
        Frame frame = new Frame(screenshot);
        switch (stage) {
            case CLONE:
                return chooserTitle.near(frame, 100, 1725) && cloneBadge.near(frame, 790, 1963)
                        ? new Point(775, 1945) : null;
            case CONTACT:
                if (!contactsTitle.near(frame, 422, 114)) return null;
                int contact = contactName.findUniqueRow(frame, 197, 260, 2090);
                return contact < 0 ? null : new Point(332, contact + 28);
            case CONFIRM:
                return confirmName.near(frame, 210, 1376) && cancel.near(frame, 285, 2128)
                        && send.near(frame, 650, 2128) && emptyMessage.near(frame, 95, 1951)
                        && matchesAttachment(frame, original)
                        ? new Point(723, 2164) : null;
            default:
                return null;
        }
    }

    private static boolean matchesAttachment(Frame frame, Bitmap original) {
        if (original == null || original.getWidth() != WIDTH || original.getHeight() != HEIGHT) return false;
        Bitmap thumbnail = Bitmap.createScaledBitmap(original, 171, 380, true);
        try {
            Frame expected = new Frame(thumbnail);
            for (int top = 1495; top <= 1503; top++) {
                for (int left = 451; left <= 459; left++) {
                    int matched = 0;
                    int samples = 0;
                    for (int y = 14; y < expected.height - 14; y += 8) {
                        for (int x = 12; x < expected.width - 12; x += 7) {
                            int pixel = expected.at(x, y);
                            if (luma(pixel) >= 205 && !isColorful(pixel)) continue;
                            samples++;
                            if (close(pixel, frame.at(left + x, top + y), 42)) matched++;
                        }
                    }
                    if (samples >= 45 && matched >= samples * .80) return true;
                }
            }
            return false;
        } finally {
            thumbnail.recycle();
        }
    }

    private static Pattern read(AssetManager assets, String name, boolean color) throws IOException {
        try (InputStream in = assets.open("wechat/" + name + ".png")) {
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            if (bitmap == null) throw new IOException("Missing share screen pattern: " + name);
            try {
                return new Pattern(new Frame(bitmap), color);
            } finally {
                bitmap.recycle();
            }
        }
    }

    private static int luma(int rgb) {
        return ((rgb >> 16 & 255) * 3 + (rgb >> 8 & 255) * 6 + (rgb & 255)) / 10;
    }

    private static boolean isColorful(int rgb) {
        int red = rgb >> 16 & 255;
        int green = rgb >> 8 & 255;
        int blue = rgb & 255;
        return Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue)) > 75;
    }

    private static boolean close(int a, int b, int tolerance) {
        return Math.abs((a >> 16 & 255) - (b >> 16 & 255)) <= tolerance
                && Math.abs((a >> 8 & 255) - (b >> 8 & 255)) <= tolerance
                && Math.abs((a & 255) - (b & 255)) <= tolerance;
    }

    private static final class Frame {
        final int width;
        final int height;
        final int[] pixels;

        Frame(Bitmap bitmap) {
            width = bitmap.getWidth();
            height = bitmap.getHeight();
            pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        }

        int at(int x, int y) {
            return pixels[y * width + x];
        }
    }

    private static final class Pattern {
        final Frame model;
        final boolean color;

        Pattern(Frame model, boolean color) {
            this.model = model;
            this.color = color;
        }

        boolean near(Frame frame, int x, int y) {
            for (int j = y - 4; j <= y + 4; j++) {
                for (int i = x - 4; i <= x + 4; i++) {
                    if (at(frame, i, j)) return true;
                }
            }
            return false;
        }

        int findUniqueRow(Frame frame, int x, int start, int end) {
            int match = -1;
            for (int y = start; y <= end; y++) {
                if (!at(frame, x, y) && !at(frame, x - 1, y) && !at(frame, x + 1, y)) continue;
                if (match >= 0 && y - match > 5) return -1;
                if (match < 0) match = y;
            }
            return match;
        }

        private boolean at(Frame frame, int left, int top) {
            int ink = 0;
            int overlap = 0;
            int extra = 0;
            for (int y = 0; y < model.height; y += 3) {
                for (int x = 0; x < model.width; x += 3) {
                    int expected = model.at(x, y);
                    int observed = frame.at(left + x, top + y);
                    if (color) {
                        ink++;
                        if (close(expected, observed, 38)) overlap++;
                    } else if (luma(expected) < 120) {
                        ink++;
                        if (luma(observed) < 145) overlap++;
                    } else if (luma(expected) > 185 && luma(observed) < 115) {
                        extra++;
                    }
                }
            }
            return ink > 25 && overlap >= ink * .93 && extra <= ink * .09;
        }
    }
}
