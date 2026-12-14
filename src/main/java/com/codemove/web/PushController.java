package com.codemove.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.codemove.admin.LoginAdmin;
import com.codemove.member.LoginMember;
import com.codemove.notification.NotificationService;
import com.codemove.notification.PushSubscription;
import com.codemove.notification.WebPushService;
import com.codemove.web.admin.AdminAuthController;
import com.codemove.web.user.HomeController;

import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;

/**
 * 이 기기에서 휴대폰 알림(웹 푸시) 켜기 · 끄기 (js/push.js).
 * role: member(고객 앱) | admin(관리자 웹) — 누구의 구독인지는 세션의 로그인 정보로만 정한다.
 */
@RestController
@RequestMapping("/push")
@RequiredArgsConstructor
public class PushController {

	private final WebPushService webPush;

	@GetMapping("/key")
	public Map<String, String> key() {
		return Map.of("key", webPush.publicKey());
	}

	@PostMapping("/on")
	public ResponseEntity<Map<String, Object>> on(@RequestParam String role, @RequestParam String endpoint, @RequestParam String p256dh,
			@RequestParam String auth, HttpSession session) {
		Long owner = owner(role, session);
		if (owner == null) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "로그인이 필요해요."));
		}
		try {
			webPush.subscribe(type(role), owner, new PushSubscription(endpoint, p256dh, auth));
			return ResponseEntity.ok(Map.of("ok", true));
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
		}
	}

	@PostMapping("/off")
	public ResponseEntity<Map<String, Object>> off(@RequestParam String role, @RequestParam String endpoint, HttpSession session) {
		if (owner(role, session) == null) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "로그인이 필요해요."));
		}
		webPush.unsubscribe(type(role), endpoint);
		return ResponseEntity.ok(Map.of("ok", true));
	}

	private static String type(String role) {
		return "admin".equals(role) ? NotificationService.TO_ADMIN : NotificationService.TO_MEMBER;
	}

	private static Long owner(String role, HttpSession session) {
		if ("admin".equals(role)) {
			return session.getAttribute(AdminAuthController.ADMIN_KEY) instanceof LoginAdmin a
					&& Boolean.TRUE.equals(session.getAttribute(AdminAuthController.PW_CHANGED_KEY)) ? a.adminId() : null;
		}
		return session.getAttribute(HomeController.LOGIN_KEY) instanceof LoginMember m ? m.memberId() : null;
	}
}
