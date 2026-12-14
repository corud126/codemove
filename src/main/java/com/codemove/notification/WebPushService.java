package com.codemove.notification;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

/**
 * 웹 푸시: 알림을 켠 브라우저 · 휴대폰에 보낸다 (앱 설치 · 사업자등록 없이 무료).
 * 키(codemove.notification.push.*)가 비어 있으면 기능 전체가 꺼지고 화면의 켜기 버튼도 보이지 않는다.
 * 푸시가 실패해도 업무와 앱 안 알림에는 영향이 없다 (로그만 남김).
 */
@Slf4j
@Service
public class WebPushService {

	/** 브라우저 회사의 푸시 서버만 허용 (받은 주소로 서버가 요청을 보내므로 다른 주소는 막는다) */
	private static final Pattern PUSH_HOST = Pattern.compile(
			"fcm\\.googleapis\\.com|jmt17\\.google\\.com|([a-z0-9-]+\\.)*push\\.services\\.mozilla\\.com|([a-z0-9-]+\\.)+push\\.apple\\.com|([a-z0-9-]+\\.)+notify\\.windows\\.com");
	private static final int ENDPOINT_MAX = 1000;
	private static final Duration TTL = Duration.ofDays(1);

	private final PushSubscriptionMapper mapper;
	private final ObjectMapper json;
	private final String publicKey;
	private final String subject;
	private final ECPrivateKey privateKey;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	public WebPushService(PushSubscriptionMapper mapper, ObjectMapper json,
			@Value("${codemove.notification.push.public-key:}") String publicKey,
			@Value("${codemove.notification.push.private-key:}") String privateKey,
			@Value("${codemove.notification.push.subject:}") String subject) throws GeneralSecurityException {
		this.mapper = mapper;
		this.json = json;
		this.publicKey = publicKey;
		this.subject = subject;
		this.privateKey = publicKey.isBlank() || privateKey.isBlank() ? null : WebPushCrypto.privateKey(WebPushCrypto.decode(privateKey));
	}

	public boolean isEnabled() {
		return privateKey != null;
	}

	/** 브라우저가 구독할 때 쓰는 서버 공개키 (꺼져 있으면 빈 값) */
	public String publicKey() {
		return isEnabled() ? publicKey : "";
	}

	// ==================== 켜기 · 끄기 ====================

	/**
	 * 이 기기에서 알림 켜기. 같은 기기를 다른 회원이 쓰던 구독은 지금 사람 것으로 바뀐다.
	 *
	 * @throws IllegalArgumentException 푸시 주소 · 키 형식이 맞지 않을 때
	 */
	@Transactional
	public void subscribe(String receiverType, Long ownerId, PushSubscription s) {
		if (!isEnabled() || !valid(s)) {
			throw new IllegalArgumentException("이 브라우저에서는 알림을 켤 수 없어요.");
		}
		mapper.delete(receiverType, s.endpoint());
		mapper.insert(receiverType, ownerId, s);
	}

	@Transactional
	public void unsubscribe(String receiverType, String endpoint) {
		mapper.delete(receiverType, endpoint);
	}

	/** 회원 탈퇴: 켜 둔 기기를 모두 지운다 */
	public void forgetMember(Long memberId) {
		if (isEnabled()) {
			mapper.deleteByMember(memberId);
		}
	}

	static boolean valid(PushSubscription s) {
		try {
			if (s.endpoint() == null || s.endpoint().length() > ENDPOINT_MAX) {
				return false;
			}
			URI uri = URI.create(s.endpoint());
			boolean hostOk = "https".equals(uri.getScheme()) && uri.getUserInfo() == null && uri.getPort() == -1 && uri.getHost() != null
					&& PUSH_HOST.matcher(uri.getHost()).matches();
			if (!hostOk || WebPushCrypto.decode(s.authKey()).length != 16) {
				return false;
			}
			WebPushCrypto.publicKey(WebPushCrypto.decode(s.p256dh()));
			return true;
		} catch (GeneralSecurityException | RuntimeException e) {
			return false;
		}
	}

	// ==================== 보내기 ====================

	/** 이 회원이 알림을 켠 기기가 있는지 (조회 실패는 없음으로) */
	public boolean hasMemberDevice(Long memberId) {
		return !devices(() -> mapper.selectByMember(memberId)).isEmpty();
	}

	public void sendToMember(Long memberId, String title, String content, String link) {
		send(devices(() -> mapper.selectByMember(memberId)), title, content, link == null ? "/notifications" : link);
	}

	public void sendToAdmins(String title, String content, String link) {
		send(devices(() -> mapper.selectForAdmins()), title, content, link == null ? "/admin" : link);
	}

	private List<PushSubscription> devices(java.util.function.Supplier<List<PushSubscription>> query) {
		if (!isEnabled()) {
			return List.of();
		}
		try {
			return query.get();
		} catch (RuntimeException e) {
			log.warn("푸시 구독 조회 실패", e);
			return List.of();
		}
	}

	/** 기기마다 따로 보낸다. 응답은 기다리지 않음 */
	private void send(List<PushSubscription> devices, String title, String content, String link) {
		if (devices.isEmpty()) {
			return;
		}
		Map<String, String> payload = new LinkedHashMap<>();
		payload.put("title", title);
		payload.put("body", content);
		payload.put("url", link);
		byte[] plain = json.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
		for (PushSubscription s : devices) {
			try {
				http.sendAsync(request(s, plain), HttpResponse.BodyHandlers.ofString())
						.whenComplete((res, e) -> done(s, res, e));
			} catch (GeneralSecurityException | RuntimeException e) {
				log.warn("푸시 만들기 실패", e);
			}
		}
	}

	HttpRequest request(PushSubscription s, byte[] plain) throws GeneralSecurityException {
		URI uri = URI.create(s.endpoint());
		String token = WebPushCrypto.vapidToken("https://" + uri.getHost(), subject, Instant.now().plus(Duration.ofHours(12)).getEpochSecond(),
				privateKey);
		return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
				.header("Authorization", "vapid t=" + token + ", k=" + publicKey)
				.header("Content-Encoding", "aes128gcm")
				.header("Content-Type", "application/octet-stream")
				.header("TTL", String.valueOf(TTL.toSeconds()))
				.header("Urgency", "high")
				.POST(HttpRequest.BodyPublishers.ofByteArray(
						WebPushCrypto.encrypt(plain, WebPushCrypto.decode(s.p256dh()), WebPushCrypto.decode(s.authKey()))))
				.build();
	}

	/** 404 · 410 = 브라우저에서 알림을 끄거나 지운 기기 → 구독 정리 */
	private void done(PushSubscription s, HttpResponse<String> res, Throwable e) {
		String host = URI.create(s.endpoint()).getHost();
		if (e != null) {
			log.warn("푸시 전송 실패 {} {}", host, e.toString());
		} else if (res.statusCode() == 404 || res.statusCode() == 410) {
			try {
				mapper.deleteEndpoint(s.endpoint());
			} catch (RuntimeException ex) {
				log.warn("끊긴 푸시 구독 정리 실패", ex);
			}
		} else if (res.statusCode() >= 300) {
			log.warn("푸시 거절 {} {} {}", host, res.statusCode(), res.body());
		} else {
			log.info("푸시 전송 {} {}", host, res.statusCode());
		}
	}
}
