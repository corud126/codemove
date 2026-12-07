package com.codemove.videoanalysis;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import lombok.extern.slf4j.Slf4j;

/**
 * Gemini generateContent 로 영상을 분석한다.
 * 작은 영상(INLINE_MAX_BYTES 이하)은 base64 로 요청에 바로 넣고, 큰 영상은 Files API 로 올려 처리(ACTIVE)를 기다린 뒤 분석하고 바로 지운다.
 * 429 · 5xx · 연결 오류는 maxRetries 번까지 다시 시도한다 (1초 → 2초 …). 키는 서버 설정에만 두고 화면에 내보내지 않는다.
 */
@Slf4j
@Component
@org.springframework.boot.context.properties.EnableConfigurationProperties(VideoAnalysisProperties.class)
public class GeminiVideoClient {

	/** 요청 전체 20MB 한도 안에서 base64(약 1.33배) · 프롬프트를 고려한 인라인 기준 */
	public static final long INLINE_MAX_BYTES = 14L * 1024 * 1024;
	private static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() {
	};

	private final VideoAnalysisProperties.Gemini config;
	private final RestClient restClient;

	/** promptByModality: 입력 토큰을 종류별로 (VIDEO · AUDIO · TEXT …) */
	public record Usage(int promptTokens, int outputTokens, int thoughtsTokens, int totalTokens, int cachedTokens,
			Map<String, Integer> promptByModality) {
	}

	/**
	 * text: 모델이 돌려준 JSON 글 · retries: 다시 시도한 횟수 · apiMs: 분석 요청 시간(재시도 포함)
	 * fileUploadMs: Files API 업로드 + 처리 대기 시간 (인라인이면 0) · transfer: INLINE | FILE_API · model: 실제로 쓴 모델
	 */
	public record Response(String text, String modelVersion, Usage usage, int retries, long apiMs, long fileUploadMs,
			String transfer, String model) {
	}

	/** code: NO_KEY · HTTP_4xx · HTTP_402(크레딧 · 결제) · HTTP_429 · HTTP_5xx · NETWORK · EMPTY · BLOCKED · IO · FILE */
	public static class GeminiException extends RuntimeException {

		private final String code;
		private final int retries;

		GeminiException(String code, String message, int retries) {
			super(message);
			this.code = code;
			this.retries = retries;
		}

		public String code() {
			return code;
		}

		public int retries() {
			return retries;
		}
	}

	public GeminiVideoClient(VideoAnalysisProperties properties) {
		this.config = properties.gemini();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build());
		factory.setReadTimeout(Duration.ofSeconds(config.timeoutSec()));
		this.restClient = RestClient.builder().requestFactory(factory).build();
	}

	public boolean enabled() {
		return config.enabled();
	}

	public String model() {
		return config.model();
	}

	public Response analyze(Path video, String mimeType, String prompt) {
		return analyze(video, mimeType, prompt, null, null, true);
	}

	/**
	 * model: 이번에만 쓸 주 모델 (비우면 설정값, 예비 모델은 그대로 뒤에 붙음)
	 * fps: 영상을 초당 몇 장으로 볼지 (비우면 Gemini 기본 1장, 높이면 빠르게 지나간 물건을 덜 놓치지만 영상 토큰이 늘어남)
	 */
	public Response analyze(Path video, String mimeType, String prompt, String model, Double fps, boolean useFallback) {
		return analyze(video, mimeType, prompt, model, fps, useFallback, AnalysisPrompt.responseSchema());
	}

	/** 응답 형식(responseSchema)을 직접 정하는 버전: 견적서 사진처럼 영상이 아닌 파일도 같은 방식으로 보낸다 (fps 는 null) */
	public Response analyze(Path video, String mimeType, String prompt, String model, Double fps, boolean useFallback,
			Map<String, Object> responseSchema) {
		Prepared prepared = prepare(video, mimeType);
		try {
			return analyzePrepared(prepared, prompt, model, fps, useFallback, responseSchema);
		} finally {
			release(prepared);
		}
	}

	/**
	 * 보낼 준비가 된 영상: part(inline_data 또는 file_data) · remoteFile(Files API 파일 이름, 인라인이면 null) · uploadMs(업로드 + 처리 대기)
	 * 같은 영상을 여러 번 분석할 때(반복 합치기) 한 번만 올려 함께 쓰고, 다 쓰면 release
	 */
	public record Prepared(Map<String, Object> part, String remoteFile, long uploadMs) {

		public String transfer() {
			return remoteFile == null ? "INLINE" : "FILE_API";
		}
	}

	/** 14MB 이하는 인라인, 넘으면 Files API 로 나눠 올리고(재개 가능) 처리(ACTIVE)될 때까지 기다린다 */
	public Prepared prepare(Path video, String mimeType) {
		if (!config.enabled()) {
			throw new GeminiException("NO_KEY", "Gemini API 키가 설정되지 않았어요.", 0);
		}
		long size;
		try {
			size = Files.size(video);
		} catch (IOException e) {
			throw new GeminiException("IO", "영상 파일을 읽지 못했어요: " + e.getMessage(), 0);
		}
		long uploadStart = System.currentTimeMillis();
		if (size <= INLINE_MAX_BYTES) {
			try {
				return new Prepared(Map.of("inline_data",
						Map.of("mime_type", mimeType, "data", Base64.getEncoder().encodeToString(Files.readAllBytes(video)))), null, 0);
			} catch (IOException e) {
				throw new GeminiException("IO", "영상 파일을 읽지 못했어요: " + e.getMessage(), 0);
			}
		}
		Map<?, ?> file = uploadFile(video, mimeType, size);
		String remoteFile = String.valueOf(file.get("name"));
		waitActive(remoteFile, file);
		return new Prepared(Map.of("file_data", Map.of("mime_type", mimeType, "file_uri", String.valueOf(file.get("uri")))), remoteFile,
				System.currentTimeMillis() - uploadStart);
	}

	/** Files API 에 올린 파일을 지운다 (인라인이면 할 일 없음) */
	public void release(Prepared prepared) {
		if (prepared != null && prepared.remoteFile() != null) {
			deleteQuietly(prepared.remoteFile());
		}
	}

	/** 준비된 영상으로 분석만 (올린 파일은 지우지 않음 — 호출한 쪽이 release) */
	public Response analyzePrepared(Prepared prepared, String prompt, String model, Double fps, boolean useFallback,
			Map<String, Object> responseSchema) {
		Map<String, Object> videoPart = prepared.part();
		String remoteFile = prepared.remoteFile();
		long fileUploadMs = prepared.uploadMs();
		if (fps != null && fps > 0) {
			Map<String, Object> withFps = new LinkedHashMap<>(videoPart);
			withFps.put("video_metadata", Map.of("fps", fps));
			videoPart = withFps;
		}
			Map<String, Object> generation = new LinkedHashMap<>();
			generation.put("temperature", 0);
			generation.put("responseMimeType", "application/json");
			generation.put("responseSchema", responseSchema);
			if (!config.thinkingLevel().isEmpty()) {
				generation.put("thinkingConfig", Map.of("thinkingLevel", config.thinkingLevel()));
			}
			Map<String, Object> body = Map.of(
					"contents", List.of(Map.of("role", "user", "parts", List.of(videoPart, Map.of("text", prompt)))),
					"generationConfig", generation);
			// 주 모델이 혼잡(503) · 한도(429) · 연결 실패면 예비 모델로 (팀 기준과 같음). 실제로 쓴 모델을 기록한다
			List<String> models = new java.util.ArrayList<>(List.of(model == null || model.isBlank() ? config.model() : model.trim()));
			if (useFallback) {
				config.fallbackModels().stream().filter(m -> !models.contains(m)).forEach(models::add);
			}
			long start = System.currentTimeMillis();
			int[] retries = { 0 };
			GeminiException last = null;
			for (String candidate : models) {
				String url = config.baseUrl() + "/models/" + candidate + ":generateContent";
				try {
					Map<String, Object> res = withRetry(retries, () -> restClient.post().uri(url).header("x-goog-api-key", config.apiKey())
							.contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JSON));
					Response r = toResponse(res, retries[0], System.currentTimeMillis() - start);
					return new Response(r.text(), r.modelVersion(), r.usage(), r.retries(), r.apiMs(), fileUploadMs,
							remoteFile == null ? "INLINE" : "FILE_API", candidate);
				} catch (GeminiException e) {
					last = e;
					if (!List.of("HTTP_429", "HTTP_5xx", "NETWORK").contains(e.code())) {
						throw e;
					}
					log.info("Gemini {} 실패({}), 다음 모델로", candidate, e.code());
				}
			}
			throw last;
	}

	/** 나눠 올리는 크기 (Files API 는 256KB 의 배수) */
	static final int CHUNK_BYTES = 8 * 1024 * 1024;
	/** 한 조각이 연결 끊김 등으로 실패했을 때 이어 올리기를 시도하는 횟수 */
	static final int CHUNK_RETRIES = 5;

	/**
	 * Files API 재개 가능 업로드: 시작 요청으로 업로드 주소를 받고, 8MB 씩 나눠 올리며 마지막 조각에서 마무리.
	 * 조각 하나가 끊기면(느린 휴대폰 · 와이파이, 2026-12-07 300~500MB 한 번에 올리기가 20초 만에 연결 초기화로 실패) 서버가 받은 위치를 물어
	 * 그 뒤부터 다시 올린다 (조각마다 최대 CHUNK_RETRIES 번)
	 */
	private Map<?, ?> uploadFile(Path video, String mimeType, long size) {
		String uploadBase = config.baseUrl().replaceFirst("/v1beta$", "/upload/v1beta") + "/files";
		String uploadUrl;
		try {
			ResponseEntity<Void> start = restClient.post().uri(uploadBase).header("x-goog-api-key", config.apiKey())
					.header("X-Goog-Upload-Protocol", "resumable").header("X-Goog-Upload-Command", "start")
					.header("X-Goog-Upload-Header-Content-Length", String.valueOf(size))
					.header("X-Goog-Upload-Header-Content-Type", mimeType).contentType(MediaType.APPLICATION_JSON)
					.body(Map.of("file", Map.of("display_name", video.getFileName().toString()))).retrieve().toBodilessEntity();
			uploadUrl = start.getHeaders().getFirst("X-Goog-Upload-URL");
		} catch (HttpStatusCodeException e) {
			throw new GeminiException("FILE", "영상 업로드 시작 실패 " + e.getStatusCode().value() + ": " + shorten(e.getResponseBodyAsString()), 0);
		} catch (ResourceAccessException e) {
			throw new GeminiException("NETWORK", "영상 업로드 연결 실패: " + e.getMessage(), 0);
		}
		if (uploadUrl == null) {
			throw new GeminiException("FILE", "업로드 주소를 받지 못했어요.", 0);
		}
		java.net.URI uri = java.net.URI.create(uploadUrl);
		long offset = 0;
		int failures = 0;
		try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(video, java.nio.file.StandardOpenOption.READ)) {
			while (true) {
				int length = (int) Math.min(CHUNK_BYTES, size - offset);
				boolean last = offset + length >= size;
				java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(length);
				while (buf.hasRemaining() && ch.read(buf, offset + buf.position()) >= 0) {
					// 끝까지 읽기
				}
				try {
					ResponseEntity<Map<String, Object>> res = restClient.post().uri(uri).header("X-Goog-Upload-Offset", String.valueOf(offset))
							.header("X-Goog-Upload-Command", last ? "upload, finalize" : "upload").contentLength(length)
							.contentType(MediaType.parseMediaType(mimeType)).body(buf.array()).retrieve().toEntity(JSON);
					if (last) {
						Map<String, Object> body = res.getBody();
						if (body == null || !(body.get("file") instanceof Map<?, ?> file) || file.get("name") == null) {
							throw new GeminiException("FILE", "업로드 응답에 파일 정보가 없어요: " + body, 0);
						}
						return file;
					}
					offset += length;
					failures = 0;
				} catch (HttpStatusCodeException e) {
					if (e.getStatusCode().value() < 500 || ++failures > CHUNK_RETRIES) {
						throw new GeminiException("FILE", "영상 업로드 실패 " + e.getStatusCode().value() + ": " + shorten(e.getResponseBodyAsString()), 0);
					}
					offset = resumeOffset(uri, offset);
				} catch (ResourceAccessException e) {
					if (++failures > CHUNK_RETRIES) {
						throw new GeminiException("NETWORK", "영상 업로드 연결 실패(" + CHUNK_RETRIES + "번 이어 올리기 실패): " + e.getMessage(), 0);
					}
					log.info("영상 업로드 끊김 ({}/{}MB), 이어 올리기 {}회", offset / 1048576, size / 1048576, failures);
					sleep(1000L << Math.min(failures - 1, 4));
					offset = resumeOffset(uri, offset);
				}
			}
		} catch (IOException e) {
			throw new GeminiException("IO", "영상 파일을 읽지 못했어요: " + e.getMessage(), 0);
		}
	}

	/** 끊긴 뒤 서버가 받은 크기 (query). 묻지 못하면 마지막으로 성공한 위치부터 */
	private long resumeOffset(java.net.URI uri, long fallback) {
		try {
			ResponseEntity<Void> q = restClient.post().uri(uri).header("X-Goog-Upload-Command", "query").retrieve().toBodilessEntity();
			String received = q.getHeaders().getFirst("X-Goog-Upload-Size-Received");
			return received == null ? fallback : Long.parseLong(received);
		} catch (RestClientException | NumberFormatException e) {
			return fallback;
		}
	}

	/** 업로드한 영상이 처리(PROCESSING → ACTIVE)될 때까지 2초마다 확인. 실패 · 시간 초과면 지우고 예외 */
	private void waitActive(String name, Map<?, ?> file) {
		long deadline = System.currentTimeMillis() + config.timeoutSec() * 1000L;
		Object state = file.get("state");
		while (!"ACTIVE".equals(state)) {
			if ("FAILED".equals(state) || System.currentTimeMillis() > deadline) {
				deleteQuietly(name);
				throw new GeminiException("FILE", "영상 처리 " + ("FAILED".equals(state) ? "실패" : "시간 초과") + " (" + name + ")", 0);
			}
			sleep(2000);
			try {
				Map<String, Object> res = restClient.get().uri(config.baseUrl() + "/" + name).header("x-goog-api-key", config.apiKey())
						.retrieve().body(JSON);
				state = res == null ? null : res.get("state");
			} catch (RestClientException e) {
				log.info("영상 처리 상태 확인 실패, 다시 확인: {}", e.getMessage());
			}
		}
	}

	private void deleteQuietly(String name) {
		try {
			restClient.delete().uri(config.baseUrl() + "/" + name).header("x-goog-api-key", config.apiKey()).retrieve()
					.toBodilessEntity();
		} catch (RestClientException e) {
			log.warn("Gemini 업로드 파일 삭제 실패 {} (48시간 뒤 자동 삭제)", name);
		}
	}

	/** 429 · 5xx · 연결 오류만 다시 시도. retries[0] 에 다시 시도한 횟수 */
	private <T> T withRetry(int[] retries, Supplier<T> call) {
		while (true) {
			try {
				return call.get();
			} catch (HttpStatusCodeException e) {
				int status = e.getStatusCode().value();
				String body = e.getResponseBodyAsString();
				// 하루 · 무료 등급 한도 초과는 기다려도 풀리지 않는다 → 같은 모델로 다시 시도하지 않음 (남은 요청을 깎지 않게)
				if (status == 429 && dailyQuota(body)) {
					throw new GeminiException("HTTP_429", "하루 사용량 한도를 넘었어요 (내일 다시, 또는 유료 등급): " + shorten(body), retries[0]);
				}
				// 402: 선불 크레딧 소진 · 결제 문제 (2026-12-02 실제 응답). 결제를 채우기 전에는 어느 모델도 안 되므로 다시 시도 · 예비 모델 없이 바로 알린다
				if (status == 402) {
					throw new GeminiException("HTTP_402", "AI 사용 크레딧이 떨어졌어요 (AI Studio 결제 확인): " + shorten(body), retries[0]);
				}
				boolean retryable = status == 429 || status >= 500;
				if (!retryable || retries[0] >= config.maxRetries()) {
					String code = status == 429 ? "HTTP_429" : status >= 500 ? "HTTP_5xx" : "HTTP_4xx";
					throw new GeminiException(code, "Gemini 오류 " + status + ": " + shorten(e.getResponseBodyAsString()), retries[0]);
				}
			} catch (ResourceAccessException e) {
				if (retries[0] >= config.maxRetries()) {
					throw new GeminiException("NETWORK", "Gemini 연결 실패(시간 초과 등): " + e.getMessage(), retries[0]);
				}
			}
			retries[0]++;
			log.info("Gemini 다시 시도 {}회", retries[0]);
			sleep(1000L << (retries[0] - 1));
		}
	}

	/** 429 응답이 하루 한도 · 무료 등급 한도인지 (분당 한도처럼 잠깐 기다리면 풀리는 것과 구분) */
	static boolean dailyQuota(String body) {
		String b = body == null ? "" : body;
		return b.contains("PerDay") || b.contains("per day") || b.contains("free_tier_requests");
	}

	private static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new GeminiException("NETWORK", "중단됨", 0);
		}
	}

	private static Response toResponse(Map<String, Object> res, int retries, long apiMs) {
		if (res == null) {
			throw new GeminiException("EMPTY", "Gemini 응답이 비어 있어요.", retries);
		}
		Usage usage = usage(res.get("usageMetadata"));
		String model = res.get("modelVersion") == null ? "" : String.valueOf(res.get("modelVersion"));
		Object candidates = res.get("candidates");
		if (!(candidates instanceof List<?> list) || list.isEmpty() || !(list.get(0) instanceof Map<?, ?> first)) {
			Object feedback = res.get("promptFeedback");
			throw new GeminiException("BLOCKED", "응답 후보가 없어요: " + feedback, retries);
		}
		StringBuilder text = new StringBuilder();
		if (first.get("content") instanceof Map<?, ?> content && content.get("parts") instanceof List<?> parts) {
			for (Object p : parts) {
				if (p instanceof Map<?, ?> part && part.get("text") != null && !Boolean.TRUE.equals(part.get("thought"))) {
					text.append(part.get("text"));
				}
			}
		}
		if (text.isEmpty()) {
			throw new GeminiException("EMPTY", "응답에 글이 없어요 (finishReason " + first.get("finishReason") + ").", retries);
		}
		return new Response(text.toString(), model, usage, retries, apiMs, 0, "", "");
	}

	private static Usage usage(Object meta) {
		if (!(meta instanceof Map<?, ?> m)) {
			return new Usage(0, 0, 0, 0, 0, Map.of());
		}
		Map<String, Integer> byModality = new LinkedHashMap<>();
		if (m.get("promptTokensDetails") instanceof List<?> details) {
			for (Object d : details) {
				if (d instanceof Map<?, ?> detail) {
					byModality.put(String.valueOf(detail.get("modality")), number(detail.get("tokenCount")));
				}
			}
		}
		return new Usage(number(m.get("promptTokenCount")), number(m.get("candidatesTokenCount")),
				number(m.get("thoughtsTokenCount")), number(m.get("totalTokenCount")), number(m.get("cachedContentTokenCount")),
				Map.copyOf(byModality));
	}

	private static int number(Object value) {
		return value instanceof Number n ? n.intValue() : 0;
	}

	private static String shorten(String s) {
		return s == null ? "" : s.length() > 500 ? s.substring(0, 500) + "…" : s;
	}
}
