package com.codemove.notification;

/**
 * 고객 알림톡 발송. 실제 발송 업체 연동 시 이 인터페이스의 구현체를 추가한다.
 * 문자 대체 발송은 기존 SmsSender, 휴대폰 푸시는 WebPushService 를 쓴다.
 */
public interface MessageSender {

	/** 고객 알림톡. 실패하면 false (설정에 따라 문자로 대체) */
	boolean sendAlimtalk(String phone, String title, String content);
}
