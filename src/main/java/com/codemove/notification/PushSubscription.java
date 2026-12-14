package com.codemove.notification;

/**
 * 웹 푸시 구독 (TBL_PUSH_SUBSCRIPTION) — 알림을 켠 브라우저 · 휴대폰 하나.
 *
 * @param endpoint 브라우저 회사의 푸시 서버 주소
 * @param p256dh   기기 공개키 (base64url, 65바이트)
 * @param authKey  기기 인증값 (base64url, 16바이트)
 */
public record PushSubscription(String endpoint, String p256dh, String authKey) {
}
