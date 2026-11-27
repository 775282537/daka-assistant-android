package local.codex.attendanceschedule;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HttpsURLConnection;

final class WorkdayCalendar {
    private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
    private static final String PREFS = "workday_calendar";
    private static final String YEAR_KEY = "year.";
    private static final String STATUS_KEY = "status";
    private static final String DEFAULT_STATUS = "尚未同步班休安排";
    private static final int IO_TIMEOUT_MS = 3000;
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final String[] SOURCES = {
        "https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/",
        "https://raw.githubusercontent.com/NateScarlet/holiday-cn/master/"
    };
    private static final String[] FESTIVALS = {
        "元旦", "春节", "清明", "劳动节", "端午", "中秋", "国庆"
    };

    private final Map<Integer, Map<LocalDate, Boolean>> years;

    private WorkdayCalendar(Map<Integer, Map<LocalDate, Boolean>> years) {
        this.years = years;
    }

    static WorkdayCalendar load(Context context) {
        return fromCache(preferences(context).getAll(), LocalDate.now(CHINA).getYear());
    }

    static WorkdayCalendar fromCache(Map<String, ?> values, int currentYear) {
        Map<Integer, Map<LocalDate, Boolean>> accepted = new HashMap<>();
        for (int year = currentYear - 1; year <= currentYear + 1; year++) {
            Object data = values.get(YEAR_KEY + year);
            if (data instanceof String) {
                try {
                    accepted.put(year, parse((String) data, year));
                } catch (JSONException invalidCache) {
                    // A malformed snapshot must not license weekday fallback.
                }
            }
        }
        return new WorkdayCalendar(accepted);
    }

    boolean hasYear(int year) {
        return years.containsKey(year);
    }

    boolean isWorkday(LocalDate date) {
        int year = date.getYear();
        // Next year's New Year schedule can include dates in the preceding December.
        for (int noticeYear = year + 1; noticeYear >= year - 1; noticeYear--) {
            Map<LocalDate, Boolean> exceptions = years.get(noticeYear);
            if (exceptions != null && exceptions.containsKey(date)) {
                return !exceptions.get(date);
            }
        }
        if (!hasYear(year)) {
            return false;
        }
        DayOfWeek weekday = date.getDayOfWeek();
        return weekday != DayOfWeek.SATURDAY && weekday != DayOfWeek.SUNDAY;
    }

    static String status(Context context) {
        return preferences(context).getString(STATUS_KEY, DEFAULT_STATUS);
    }

    static synchronized String refresh(Context context) {
        int currentYear = LocalDate.now(CHINA).getYear();
        SharedPreferences prefs = preferences(context);
        WorkdayCalendar previous = fromCache(prefs.getAll(), currentYear);
        SharedPreferences.Editor update = prefs.edit();

        String current = refreshYear(update, currentYear, previous.hasYear(currentYear));
        String next = refreshYear(update, currentYear + 1, previous.hasYear(currentYear + 1));
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(YEAR_KEY) && !key.equals(YEAR_KEY + (currentYear - 1))
                    && !key.equals(YEAR_KEY + currentYear)
                    && !key.equals(YEAR_KEY + (currentYear + 1))) {
                update.remove(key);
            }
        }
        String result = current + "\n" + next;
        if (!update.putString(STATUS_KEY, result).commit()) {
            return "无法保存班休缓存";
        }
        return result;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String refreshYear(SharedPreferences.Editor update, int year, boolean hasCache) {
        int missingResponses = 0;
        for (String source : SOURCES) {
            try {
                String data = fetch(source + year + ".json");
                if (data == null) {
                    missingResponses++;
                    continue;
                }
                parse(data, year);
                update.putString(YEAR_KEY + year, data);
                return year + " 年班休已同步";
            } catch (IOException | JSONException | SecurityException failure) {
                // Try the documented mirror. Never replace a good cache with a failed response.
            }
        }
        if (hasCache) {
            return year + " 年更新未成功，使用已校验缓存";
        }
        if (missingResponses == SOURCES.length) {
            return year + " 年班休数据尚未收录";
        }
        return year + " 年班休数据暂时无法同步";
    }

    private static String fetch(String address) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(address).openConnection();
        long started = System.nanoTime();
        try {
            connection.setConnectTimeout(IO_TIMEOUT_MS);
            connection.setReadTimeout(IO_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            if (status == HttpsURLConnection.HTTP_NOT_FOUND) {
                return null;
            }
            if (status != HttpsURLConnection.HTTP_OK || connection.getContentLength() > MAX_RESPONSE_BYTES) {
                throw new IOException("Invalid holiday API response");
            }
            try (InputStream stream = connection.getInputStream();
                    ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    if (body.size() + count > MAX_RESPONSE_BYTES
                            || System.nanoTime() - started > TimeUnit.SECONDS.toNanos(7)) {
                        throw new IOException("Holiday API transfer limit exceeded");
                    }
                    body.write(buffer, 0, count);
                }
                return new String(body.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static Map<LocalDate, Boolean> parse(String body, int year) throws JSONException {
        JSONTokener tokens = new JSONTokener(body);
        Object payload = tokens.nextValue();
        if (!(payload instanceof JSONObject) || tokens.nextClean() != 0) {
            throw new JSONException("Expected a single holiday API object");
        }
        JSONObject root = (JSONObject) payload;
        Object sourceYear = root.get("year");
        if (!(sourceYear instanceof Integer) || (Integer) sourceYear != year) {
            throw new JSONException("Unexpected holiday schedule year");
        }

        boolean hasNotice = false;
        JSONArray papers = root.getJSONArray("papers");
        for (int i = 0; i < papers.length(); i++) {
            Object paper = papers.get(i);
            hasNotice |= paper instanceof String && isGovernmentNotice((String) paper);
        }
        if (!hasNotice) {
            throw new JSONException("Missing State Council reference");
        }

        JSONArray days = root.getJSONArray("days");
        Map<LocalDate, Boolean> exceptions = new HashMap<>();
        Set<String> includedFestivals = new HashSet<>();
        for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.getJSONObject(i);
            Object rawDate = day.get("date");
            Object isOff = day.get("isOffDay");
            Object name = day.get("name");
            if (!(rawDate instanceof String) || !(isOff instanceof Boolean)
                    || !(name instanceof String) || ((String) name).trim().isEmpty()) {
                throw new JSONException("Invalid holiday entry");
            }
            LocalDate date = parseDate((String) rawDate, year);
            Boolean old = exceptions.put(date, (Boolean) isOff);
            if (old != null && !old.equals(isOff)) {
                throw new JSONException("Conflicting holiday entries");
            }
            if ((Boolean) isOff && date.getYear() == year) {
                for (String festival : FESTIVALS) {
                    if (((String) name).contains(festival)) {
                        includedFestivals.add(festival);
                    }
                }
            }
        }
        if (includedFestivals.size() != FESTIVALS.length) {
            throw new JSONException("Holiday schedule misses an annual festival");
        }
        return exceptions;
    }

    private static LocalDate parseDate(String value, int year) throws JSONException {
        LocalDate date;
        try {
            date = LocalDate.parse(value);
        } catch (java.time.format.DateTimeParseException invalid) {
            throw new JSONException("Invalid holiday date");
        }
        if (date.getYear() == year
                || date.getYear() == year - 1 && date.getMonth() == Month.DECEMBER
                || date.getYear() == year + 1 && date.getMonth() == Month.JANUARY) {
            return date;
        }
        throw new JSONException("Holiday date falls outside the notice year");
    }

    private static boolean isGovernmentNotice(String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            String path = uri.getPath();
            return "https".equalsIgnoreCase(uri.getScheme())
                    && ("www.gov.cn".equalsIgnoreCase(host) || "gov.cn".equalsIgnoreCase(host)
                        || "big5.www.gov.cn".equalsIgnoreCase(host))
                    && uri.getUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443)
                    && (path.startsWith("/zhengce/") || path.startsWith("/gongbao/"))
                    && path.endsWith(".htm");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
