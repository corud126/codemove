package com.codemove.request;

import java.io.Serializable;
import java.util.List;

/**
 * 견적 요청 작성 중 세션에 두는 값: 올린 영상 · AI 인식 결과 (요청을 내면 지운다).
 * analysisId: 진행 중이거나 끝난 AI 분석 실행 ID (분석 중 화면을 떠났다가 돌아오면 이어서 본다)
 * attempts: 지금까지 AI 분석을 시도한 횟수 (다른 영상으로 바꿔도 이어서 센다, 다시 찍기 · 재분석 한도용)
 */
public record QuoteSession(String videoName, String videoPath, List<VideoAnalyzer.Detected> detected,
		Integer analysisSec, String analysisId, int attempts) implements Serializable {

	public static final String KEY = "quoteSession";

	/** 새 영상 (분석 전) */
	public static QuoteSession uploaded(String videoName, String videoPath, QuoteSession previous) {
		return new QuoteSession(videoName, videoPath, null, null, null, previous == null ? 0 : previous.attempts());
	}

	public QuoteSession analyzed(List<VideoAnalyzer.Detected> result, int seconds) {
		return new QuoteSession(videoName, videoPath, List.copyOf(result), seconds, analysisId, attempts);
	}

	/** AI 분석 시작 (결과는 지우고 시도 횟수 +1) */
	public QuoteSession started(String id) {
		return new QuoteSession(videoName, videoPath, null, null, id, attempts + 1);
	}
}
