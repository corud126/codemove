package com.codemove.chat;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.codemove.videoanalysis.VideoAnalysisProperties;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * 챗봇 AI 답변 (Gemini 글 답변). 영상 분석과 같은 키를 쓰되, 채팅은 바로 답해야 하므로 짧은 대기 시간 · 재시도 없음.
 * 실패(키 없음 · 크레딧 소진 402 · 한도 429 · 시간 초과 등)하면 null → 챗봇은 기본 안내 · 상담사 연결로 넘어간다.
 * 설정: codemove.chatbot.ai.enabled · model(기본 gemini-3.8-flash) · timeout-sec(기본 20)
 */
@Slf4j
@Component
public class ChatbotAiClient {

	/** answer: 고객에게 보낼 답 · answerable: 답할 근거가 있었는지 · escalate: 상담사가 맡아야 하는 문의인지 */
	public record AiAnswer(String answer, boolean answerable, boolean escalate) {
	}

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final VideoAnalysisProperties.Gemini gemini;
	private final boolean enabled;
	private final String model;
	private final RestClient rest;

	public ChatbotAiClient(VideoAnalysisProperties properties, @Value("${codemove.chatbot.ai.enabled:true}") boolean enabled,
			@Value("${codemove.chatbot.ai.model:gemini-3.8-flash}") String model,
			@Value("${codemove.chatbot.ai.timeout-sec:20}") int timeoutSec) {
		this.gemini = properties.gemini();
		this.enabled = enabled;
		this.model = model;
		SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
		f.setConnectTimeout(Duration.ofSeconds(5));
		f.setReadTimeout(Duration.ofSeconds(timeoutSec));
		this.rest = RestClient.builder().requestFactory(f).build();
	}

	public boolean enabled() {
		return enabled && gemini.apiKey() != null && !gemini.apiKey().isBlank();
	}

	public String model() {
		return model;
	}

	/** 실패하면 null */
	public AiAnswer ask(String prompt) {
		if (!enabled()) {
			return null;
		}
		Map<String, Object> props = new LinkedHashMap<>();
		props.put("answer", Map.of("type", "STRING"));
		props.put("answerable", Map.of("type", "BOOLEAN"));
		props.put("escalate", Map.of("type", "BOOLEAN"));
		Map<String, Object> schema = Map.of("type", "OBJECT", "properties", props, "required", List.of("answer", "answerable", "escalate"));
		Map<String, Object> generation = new LinkedHashMap<>();
		generation.put("temperature", 0.2);
		generation.put("responseMimeType", "application/json");
		generation.put("responseSchema", schema);
		generation.put("thinkingConfig", Map.of("thinkingLevel", "low"));
		Map<String, Object> body = Map.of("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt)))),
				"generationConfig", generation);
		long start = System.currentTimeMillis();
		try {
			Map<?, ?> res = rest.post().uri(gemini.baseUrl() + "/models/" + model + ":generateContent")
					.header("x-goog-api-key", gemini.apiKey()).contentType(MediaType.APPLICATION_JSON).body(body).retrieve()
					.body(Map.class);
			AiAnswer a = parse(text(res));
			Object usage = res == null ? null : res.get("usageMetadata");
			log.info("챗봇 AI 답변 {}ms · {} · {}", System.currentTimeMillis() - start, model,
					usage instanceof Map<?, ?> u ? "토큰 " + u.get("totalTokenCount") : "-");
			return a;
		} catch (RestClientException | IllegalStateException e) {
			log.warn("챗봇 AI 실패 {}ms: {}", System.currentTimeMillis() - start, shorten(e.getMessage()));
			return null;
		}
	}

	/** 응답 JSON 글 → 답 (형식이 다르거나 답이 비면 null) */
	static AiAnswer parse(String raw) {
		try {
			Object v = JSON.readValue(raw == null ? "" : raw.trim(), Object.class);
			if (!(v instanceof Map<?, ?> m)) {
				return null;
			}
			String answer = m.get("answer") == null ? "" : String.valueOf(m.get("answer")).trim();
			if (answer.isEmpty()) {
				return null;
			}
			return new AiAnswer(answer.length() > 900 ? answer.substring(0, 900) : answer, Boolean.TRUE.equals(m.get("answerable")),
					Boolean.TRUE.equals(m.get("escalate")));
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static String text(Map<?, ?> res) {
		if (res == null || !(res.get("candidates") instanceof List<?> c) || c.isEmpty() || !(c.get(0) instanceof Map<?, ?> cand)
				|| !(cand.get("content") instanceof Map<?, ?> content) || !(content.get("parts") instanceof List<?> parts)) {
			throw new IllegalStateException("응답에 답이 없어요");
		}
		StringBuilder sb = new StringBuilder();
		for (Object p : parts) {
			if (p instanceof Map<?, ?> part && part.get("text") != null && !Boolean.TRUE.equals(part.get("thought"))) {
				sb.append(part.get("text"));
			}
		}
		return sb.toString();
	}

	private static String shorten(String s) {
		return s == null ? "" : s.length() > 200 ? s.substring(0, 200) : s;
	}
}
