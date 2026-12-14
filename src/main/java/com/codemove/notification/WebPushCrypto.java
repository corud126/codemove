package com.codemove.notification;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 웹 푸시 암호화 (JDK 만 사용): 내용은 받는 기기만 풀 수 있게 암호화하고(RFC 8291 · 8188 aes128gcm),
 * 보낸 서버는 VAPID 서명(RFC 8292, ES256)으로 밝힌다.
 */
final class WebPushCrypto {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int RECORD_SIZE = 4096;

	private WebPushCrypto() {
	}

	static byte[] decode(String base64url) {
		return Base64.getUrlDecoder().decode(base64url);
	}

	static String encode(byte[] bytes) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** 푸시 본문 (헤더 salt · 레코드 크기 · 서버 임시 공개키 + 암호문) */
	static byte[] encrypt(byte[] plain, byte[] devicePublic, byte[] deviceAuth) throws GeneralSecurityException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
		KeyPair pair = generator.generateKeyPair();
		byte[] salt = new byte[16];
		RANDOM.nextBytes(salt);
		return encrypt(plain, devicePublic, deviceAuth, (ECPrivateKey) pair.getPrivate(), raw((ECPublicKey) pair.getPublic()), salt);
	}

	static byte[] encrypt(byte[] plain, byte[] devicePublic, byte[] deviceAuth, ECPrivateKey serverPrivate, byte[] serverPublic,
			byte[] salt) throws GeneralSecurityException {
		KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
		agreement.init(serverPrivate);
		agreement.doPhase(publicKey(devicePublic), true);
		byte[] prkKey = hmac(deviceAuth, agreement.generateSecret());
		byte[] ikm = hmac(prkKey, concat(ascii("WebPush: info\0"), devicePublic, serverPublic, new byte[] { 1 }));
		byte[] prk = hmac(salt, ikm);
		byte[] key = Arrays.copyOf(hmac(prk, ascii("Content-Encoding: aes128gcm\0\1")), 16);
		byte[] nonce = Arrays.copyOf(hmac(prk, ascii("Content-Encoding: nonce\0\1")), 12);
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
		byte[] sealed = cipher.doFinal(concat(plain, new byte[] { 2 }));
		return concat(salt, ByteBuffer.allocate(4).putInt(RECORD_SIZE).array(), new byte[] { (byte) serverPublic.length }, serverPublic,
				sealed);
	}

	/** VAPID 토큰 (JWT ES256) */
	static String vapidToken(String audience, String subject, long expiresAtSec, ECPrivateKey privateKey) throws GeneralSecurityException {
		String head = encode(ascii("{\"typ\":\"JWT\",\"alg\":\"ES256\"}"));
		String claims = encode(ascii("{\"aud\":\"" + audience + "\",\"exp\":" + expiresAtSec + ",\"sub\":\"" + subject + "\"}"));
		Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
		signature.initSign(privateKey);
		signature.update(ascii(head + "." + claims));
		return head + "." + claims + "." + encode(signature.sign());
	}

	static ECPrivateKey privateKey(byte[] raw) throws GeneralSecurityException {
		return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1, raw), curve()));
	}

	/** 65바이트(04 · X · Y) 공개키. 형식이 다르면 예외 */
	static ECPublicKey publicKey(byte[] raw) throws GeneralSecurityException {
		if (raw.length != 65 || raw[0] != 4) {
			throw new GeneralSecurityException("P-256 공개키 형식이 아닙니다.");
		}
		ECPoint point = new ECPoint(new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)), new BigInteger(1, Arrays.copyOfRange(raw, 33, 65)));
		return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, curve()));
	}

	static byte[] raw(ECPublicKey key) {
		return concat(new byte[] { 4 }, fixed(key.getW().getAffineX()), fixed(key.getW().getAffineY()));
	}

	/** 32바이트로 맞춤 */
	static byte[] fixed(BigInteger n) {
		byte[] b = n.toByteArray();
		byte[] out = new byte[32];
		int len = Math.min(b.length, 32);
		System.arraycopy(b, b.length - len, out, 32 - len, len);
		return out;
	}

	private static ECParameterSpec curve() throws GeneralSecurityException {
		AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
		params.init(new ECGenParameterSpec("secp256r1"));
		return params.getParameterSpec(ECParameterSpec.class);
	}

	private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key, "HmacSHA256"));
		return mac.doFinal(data);
	}

	private static byte[] ascii(String s) {
		return s.getBytes(StandardCharsets.US_ASCII);
	}

	private static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] p : parts) {
			out.writeBytes(p);
		}
		return out.toByteArray();
	}
}
