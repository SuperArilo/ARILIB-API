package com.tty.api.utils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

/**
 * 计算经过的时间
 */
public class TimeFormatUtils {

    public static String format(long milliseconds, String[] units) {
        return format(milliseconds, TimeUnit.MILLISECONDS, units);
    }

    /**
     * 格式化经过的时间
     * @param duration 时间量
     * @param unit 时间单位
     * @param units 单位字符串数组
     * @return 格式化的时间字符串
     */
    public static String format(long duration, TimeUnit unit, String[] units) {
        long millis = unit.toMillis(duration);

        if (millis == 0) {
            return "0";
        }

        long days = TimeUnit.MILLISECONDS.toDays(millis);
        long hours = TimeUnit.MILLISECONDS.toHours(millis) % 24;
        long minutes = TimeUnit.MILLISECONDS.toMinutes(millis) % 60;
        long seconds = TimeUnit.MILLISECONDS.toSeconds(millis) % 60;

        return buildTimeString(days, hours, minutes, seconds, units);
    }

    /**
     * 构建时间字符串，自动省略为0的单位
     */
    private static String buildTimeString(long days, long hours, long minutes, long seconds, String[] units) {
        StringBuilder sb = new StringBuilder();

        if (days > 0) {
            sb.append(days).append(units[0]);
        }
        if (hours > 0) {
            sb.append(hours).append(units[1]);
        }
        if (minutes > 0) {
            sb.append(minutes).append(units[2]);
        }
        if (seconds > 0 || sb.isEmpty()) {
            sb.append(seconds).append(units[3]);
        }

        return sb.toString();
    }

    /**
     * 将毫秒时间戳转换为指定格式的字符串（指定时区）
     * @param timestamp 毫秒时间戳
     * @param pattern 格式模式
     * @return 格式化后的时间字符串
     */
    public static String format(long timestamp, String pattern) {
        if (timestamp == 0) return "null";
        Instant instant = Instant.ofEpochMilli(timestamp);
        LocalDateTime dateTime = LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern);
        return dateTime.format(formatter);
    }

}
