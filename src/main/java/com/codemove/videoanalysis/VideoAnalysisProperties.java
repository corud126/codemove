package com.codemove.videoanalysis;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 영상 분석 테스트 설정 (codemove.video-analysis). 키 · 단가는 application-local.yml 에만 적는다.
 * runDir: 테스트 영상 · 실행 기록 저장 폴더
 * 영상 한도: 파일 500MB (분 단위 제한 없음, 2026-12-02 결정 — 실제 고객 영상 5건 95~501MB · 1~5.6분, 길이보다 파일이 올라가는지가 고객에게 분명함).
 * 길이 대신 maxFrames(기본 600장 = 초당 2장 × 5분)로 비용을 묶는다: 영상이 길면 초당 프레임을 600 / 길이로 낮춘다.
 * minDurationSec(5초)보다 짧으면 짐을 볼 수 없어 막는다. 14MB 이하는 인라인, 넘으면 Gemini Files API.
 * 기준 파일 경로(standard-csv · alias-csv · truck-csv · testset-dir)와 적재계수(load-factor)는 각 서비스가 직접 읽는다.
 */
@ConfigurationProperties("codemove.video-analysis")
public record VideoAnalysisProperties(String runDir, Integer maxVideoMb, Integer minDurationSec, Integer maxFrames,
		List<String> allowedExtensions, Gemini gemini, Price price) {

	public VideoAnalysisProperties {
		runDir = runDir == null || runDir.isBlank() ? "uploads/video-analysis" : runDir;
		maxVideoMb = maxVideoMb == null ? 500 : maxVideoMb;
		minDurationSec = minDurationSec == null ? 5 : minDurationSec;
		maxFrames = maxFrames == null || maxFrames <= 0 ? 600 : maxFrames;
		allowedExtensions = allowedExtensions == null || allowedExtensions.isEmpty() ? List.of("mp4", "mov", "webm")
				: allowedExtensions;
		gemini = gemini == null ? new Gemini(null, null, null, null, null, null, null, null) : gemini;
		price = price == null ? new Price(null, null, null, null, null, null) : price;
	}

	/**
	 * apiKey 가 비어 있으면 영상 분석은 막고 JSON 직접 입력만 된다.
	 * thinkingLevel: 생각 수준 (팀 기준 low, 빈 값이면 보내지 않음) · fallbackModels: 주 모델이 혼잡(503) · 한도(429)일 때 차례로 쓸 모델
	 * videoFps: 기본 영상 초당 프레임 (없으면 Gemini 기본 1, house-01 에서 2 가 6톤 → 7톤)
	 */
	public record Gemini(String apiKey, String model, List<String> fallbackModels, String thinkingLevel, Double videoFps, String baseUrl,
			Integer timeoutSec, Integer maxRetries) {

		public Gemini {
			apiKey = apiKey == null ? "" : apiKey.trim();
			model = model == null || model.isBlank() ? "gemini-4-hydrogen" : model.trim();
			fallbackModels = fallbackModels == null ? List.of()
					: fallbackModels.stream().map(String::trim).filter(m -> !m.isEmpty()).toList();
			thinkingLevel = thinkingLevel == null ? "low" : thinkingLevel.trim();
			baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://generativelanguage.googleapis.com/v1beta" : baseUrl;
			timeoutSec = timeoutSec == null ? 300 : timeoutSec;
			maxRetries = maxRetries == null ? 2 : maxRetries;
		}

		public boolean enabled() {
			return !apiKey.isEmpty();
		}
	}

	/**
	 * 100만 토큰당 단가 (Google 공식 가격 페이지 Standard 등급, 출력 단가는 생각(thinking) 토큰 포함). asOf: 확인한 날 · source: 출처
	 * models: 모델(또는 응답의 modelVersion)별 단가. 실제로 응답한 버전 → 요청 모델 순서로 찾고, 없으면 기본 단가(inputPerMillion ·
	 * outputPerMillion), 그것도 없으면 '단가 미설정'.
	 */
	public record Price(BigDecimal inputPerMillion, BigDecimal outputPerMillion, Map<String, ModelPrice> models, String currency,
			String asOf, String source) {

		public Price {
			models = models == null ? Map.of() : Map.copyOf(models);
			currency = currency == null || currency.isBlank() ? "USD" : currency;
			asOf = asOf == null ? "" : asOf;
			source = source == null ? "" : source;
		}

		public boolean set() {
			return !models.isEmpty() || (inputPerMillion != null && outputPerMillion != null);
		}

		/** 응답한 버전 → 요청 모델 → 기본 단가. 없으면 null */
		public ModelPrice find(String model, String modelVersion) {
			for (String key : new String[] { modelVersion, model }) {
				if (key != null && models.containsKey(key)) {
					return models.get(key);
				}
			}
			return inputPerMillion != null && outputPerMillion != null ? new ModelPrice(inputPerMillion, outputPerMillion) : null;
		}
	}

	public record ModelPrice(BigDecimal inputPerMillion, BigDecimal outputPerMillion) {
	}
}
