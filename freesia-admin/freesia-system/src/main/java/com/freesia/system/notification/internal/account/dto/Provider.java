package com.freesia.system.notification.internal.account.dto;

import java.util.List;

/** Exact-domain defaults from Velox SmtpEmailChannel. No guessed smtp.<domain> fallback. */
public record Provider(List<String> domains, String host, int port, int sslEnabled, int starttls) {
    public static final List<Provider> KNOWN = List.of(
            new Provider(List.of("qq.com", "foxmail.com"), "smtp.qq.com", 465, 1, 0),
            new Provider(List.of("163.com"), "smtp.163.com", 465, 1, 0),
            new Provider(List.of("126.com"), "smtp.126.com", 465, 1, 0),
            new Provider(List.of("yeah.net"), "smtp.yeah.net", 465, 1, 0),
            new Provider(List.of("sina.com"), "smtp.sina.com", 465, 1, 0),
            new Provider(List.of("sina.cn"), "smtp.sina.cn", 465, 1, 0),
            new Provider(List.of("sohu.com"), "smtp.sohu.com", 465, 1, 0),
            new Provider(List.of("aliyun.com"), "smtp.aliyun.com", 465, 1, 0),
            new Provider(List.of("exmail.qq.com"), "smtp.exmail.qq.com", 465, 1, 0),
            new Provider(List.of("gmail.com", "googlemail.com"), "smtp.gmail.com", 465, 1, 0),
            new Provider(List.of("outlook.com", "hotmail.com", "live.com"), "smtp-mail.outlook.com", 587, 0, 1),
            new Provider(List.of("yahoo.com", "ymail.com"), "smtp.mail.yahoo.com", 465, 1, 0),
            new Provider(List.of("aol.com"), "smtp.aol.com", 587, 0, 1),
            new Provider(List.of("icloud.com", "me.com", "mac.com"), "smtp.mail.me.com", 587, 0, 1));
}
