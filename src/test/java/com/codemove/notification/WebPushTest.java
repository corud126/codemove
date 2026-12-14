package com.codemove.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

/** 웹 푸시 암호화 · 서명 · 주소 검사 (DB · 네트워크 없음) */
class WebPushTest {

	private static final String DEVICE_KEY = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
	private static final String DEVICE_AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

	/** RFC 8291 부록 A 의 예시 값과 바이트까지 같은지 */
	@Test
	void encryptMatchesRfc8291Example() throws Exception {
		byte[] body = WebPushCrypto.encrypt("When I grow up, I want to be a watermelon".getBytes(StandardCharsets.UTF_8),
				WebPushCrypto.decode(DEVICE_KEY), WebPushCrypto.decode(DEVICE_AUTH),
				WebPushCrypto.privateKey(WebPushCrypto.decode("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")),
				WebPushCrypto.decode("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"),
				WebPushCrypto.decode("DGv6ra1nlYgDCS1FRnbzlw"));
		assertThat(WebPushCrypto.encode(body)).isEqualTo("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
				+ "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN");
	}

	@Test
	void requestIsSignedForThePushServer() throws Exception {
		KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
		g.initialize(new ECGenParameterSpec("secp256r1"));
		KeyPair pair = g.generateKeyPair();
		String publicKey = WebPushCrypto.encode(WebPushCrypto.raw((ECPublicKey) pair.getPublic()));
		String privateKey = WebPushCrypto.encode(WebPushCrypto.fixed(((ECPrivateKey) pair.getPrivate()).getS()));
		WebPushService service = new WebPushService(null, new ObjectMapper(), publicKey, privateKey, "https://example.com");

		HttpRequest request = service.request(new PushSubscription("https://fcm.googleapis.com/fcm/send/abc", DEVICE_KEY, DEVICE_AUTH),
				"{}".getBytes(StandardCharsets.UTF_8));
		String auth = request.headers().firstValue("Authorization").orElseThrow();
		assertThat(auth).startsWith("vapid t=").endsWith(", k=" + publicKey);
		String[] jwt = auth.substring("vapid t=".length(), auth.indexOf(", k=")).split("\\.");
		assertThat(new String(WebPushCrypto.decode(jwt[1]), StandardCharsets.UTF_8)).contains("\"aud\":\"https://fcm.googleapis.com\"");
		Signature verify = Signature.getInstance("SHA256withECDSAinP1363Format");
		verify.initVerify(pair.getPublic());
		verify.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
		assertThat(verify.verify(WebPushCrypto.decode(jwt[2]))).isTrue();
	}

	/** 서버가 요청을 보낼 주소이므로 브라우저 회사의 푸시 서버만 받는다 */
	@Test
	void onlyKnownPushServersAreAccepted() {
		assertThat(valid("https://fcm.googleapis.com/fcm/send/abc")).isTrue();
		assertThat(valid("https://web.push.apple.com/abc")).isTrue();
		assertThat(valid("https://updates.push.services.mozilla.com/wpush/v2/abc")).isTrue();
		assertThat(valid("https://wns2-pn1p.notify.windows.com/w/?token=abc")).isTrue();
		assertThat(valid("http://fcm.googleapis.com/abc")).isFalse();
		assertThat(valid("https://fcm.googleapis.com.evil.com/abc")).isFalse();
		assertThat(valid("https://user@fcm.googleapis.com/abc")).isFalse();
		assertThat(valid("https://127.0.0.1/abc")).isFalse();
		assertThat(valid("https://fcm.googleapis.com:8080/abc")).isFalse();
		assertThat(WebPushService.valid(new PushSubscription("https://fcm.googleapis.com/a", "AAAA", DEVICE_AUTH))).isFalse();
		assertThat(WebPushService.valid(new PushSubscription(null, null, null))).isFalse();
	}

	/** 키가 없으면 기능이 꺼진다 (구독 조회도 하지 않음) */
	@Test
	void disabledWithoutKeys() throws Exception {
		WebPushService service = new WebPushService(null, new ObjectMapper(), "", "", "");
		assertThat(service.isEnabled()).isFalse();
		assertThat(service.publicKey()).isEmpty();
		assertThat(service.hasMemberDevice(1L)).isFalse();
		service.sendToAdmins("제목", "내용", null);
		assertThatThrownBy(() -> service.subscribe("01", 1L, new PushSubscription("https://fcm.googleapis.com/a", DEVICE_KEY, DEVICE_AUTH)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private static boolean valid(String endpoint) {
		return WebPushService.valid(new PushSubscription(endpoint, DEVICE_KEY, DEVICE_AUTH));
	}
}
