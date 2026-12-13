package com.codemove.request;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.codemove.notification.NotificationDetail;
import com.codemove.notification.NotificationService;
import com.codemove.videoanalysis.AiResultParser;
import com.codemove.videoanalysis.AnalysisOutcomePolicy;
import com.codemove.videoanalysis.AnalysisRun;
import com.codemove.videoanalysis.HouseholdCheck;
import com.codemove.videoanalysis.ItemMappingService.MappedItem;
import com.codemove.videoanalysis.VideoAnalysisService;
import com.codemove.videoanalysis.VolumeWeightService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 고객 견적 요청의 AI 영상 분석 (Gemini 1회, 기본 조건 = 관리자 영상 분석 테스트와 같은 프롬프트 · 초당 프레임).
 * 분석은 뒤에서 돌고(몇 분 걸림) 화면은 상태를 물어 본다. 고객이 화면을 떠나도 끝나면 알림을 보낸다.
 * 결과 판정(다시 찍기 · 나중에 다시 · 일부만 보임)은 AnalysisOutcomePolicy, 확인 질문은 HouseholdCheck.
 * Gemini 키가 없으면 enabled() = false → 화면은 예전처럼 VideoAnalyzer(더미)로 바로 결과를 받는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerVideoAnalysis {

	/** 확인 필요 품목에 매기는 신뢰도 (codemove.quote.review-confidence 70 미만 → 화면 '확인 필요') */
	static final int REVIEW_CONFIDENCE = 50;
	static final int SURE_CONFIDENCE = 90;
	private static final int MAX_QUANTITY = 999;

	private final VideoAnalysisService analysis;
	private final AnalysisOutcomePolicy outcomePolicy;
	private final NotificationService notificationService;

	/**
	 * state: RUNNING(분석 중) · DONE(품목 있음, outcome 이 PARTIAL 이면 안내 함께) · FAILED(다시 찍기 · 나중에 다시)
	 * · MISSING(기록 없음: 서버 재시작 등)
	 */
	public record View(String state, Long elapsedSec, List<VideoAnalyzer.Detected> detected, Integer seconds,
			AnalysisOutcomePolicy.Outcome outcome, List<String> questions) {
	}

	public boolean enabled() {
		return analysis.geminiEnabled();
	}

	/** 분석 시작 → 실행 ID. 끝나면 회원에게 알림 (화면을 떠났어도 돌아올 수 있게 /quote 로) */
	public String start(Long memberId, Path video, String fileName) {
		return analysis.startFile(video, fileName, run -> notifyDone(memberId, run));
	}

	private void notifyDone(Long memberId, AnalysisRun run) {
		if (memberId == null || run == null) {
			return;
		}
		boolean ok = run.success();
		try {
			notificationService.notifyMember(memberId, NotificationDetail.ANALYSIS_DONE.code(),
					ok ? "영상 분석 완료" : "영상 분석 확인 필요",
					ok ? "AI가 영상에서 짐을 찾았어요. 품목을 확인하고 견적 요청을 이어서 해 주세요."
							: "영상을 분석하지 못했어요. 견적 요청 화면에서 안내를 확인해 주세요.",
					"/quote");
		} catch (RuntimeException e) {
			// 알림이 실패해도 분석 결과는 화면에서 볼 수 있다
			log.warn("영상 분석 완료 알림 실패 {}", run.id(), e);
		}
	}

	public View status(String id, int attempts) {
		VideoAnalysisService.Status s = analysis.status(id);
		if (s == null) {
			return new View("MISSING", null, List.of(), null, null, List.of());
		}
		if (s.run() == null) {
			return new View("RUNNING", s.elapsedSec(), List.of(), null, null, List.of());
		}
		AnalysisRun run = s.run();
		AnalysisOutcomePolicy.Outcome outcome = outcomePolicy.evaluate(run, Math.max(1, attempts));
		List<VideoAnalyzer.Detected> detected = detected(run);
		Integer seconds = run.timings() == null || run.timings().totalMs() == null ? null
				: (int) Math.max(1, (run.timings().totalMs() + 999) / 1000);
		boolean failed = outcome.type() == AnalysisOutcomePolicy.Type.RETAKE || outcome.type() == AnalysisOutcomePolicy.Type.RETRY_LATER
				|| detected.isEmpty();
		return new View(failed ? "FAILED" : "DONE", null, detected, seconds, outcome, failed ? List.of() : questions(run));
	}

	/** 기준표에 맞춘 품목 → 화면 품목 (같은 이름 · 크기는 합침, 확인 필요는 하나라도 있으면) */
	static List<VideoAnalyzer.Detected> detected(AnalysisRun run) {
		if (run.result() == null) {
			return List.of();
		}
		Map<String, VideoAnalyzer.Detected> merged = new LinkedHashMap<>();
		for (VolumeWeightService.Line line : run.result().lines()) {
			MappedItem m = line.item();
			String name = m.standardName() != null && !m.standardName().isBlank() ? m.standardName() : m.ai().itemName();
			if (name == null || name.isBlank()) {
				continue;
			}
			String size = m.sizeCode() != null && !m.sizeCode().isBlank() ? m.sizeCode() : "02";
			int quantity = Math.max(1, m.ai().quantity());
			int confidence = m.needsReview() ? REVIEW_CONFIDENCE : SURE_CONFIDENCE;
			String key = name + "|" + size;
			VideoAnalyzer.Detected before = merged.get(key);
			if (before != null) {
				quantity = Math.min(MAX_QUANTITY, quantity + before.quantity());
				confidence = Math.min(confidence, before.confidence());
			}
			merged.put(key, new VideoAnalyzer.Detected(name.trim(), size, quantity, confidence));
		}
		return List.copyOf(merged.values());
	}

	/** 고객에게 물어볼 확인 질문 (HouseholdCheck, 중복 없이) */
	static List<String> questions(AnalysisRun run) {
		if (run.result() == null) {
			return List.of();
		}
		List<MappedItem> items = run.result().lines().stream().map(VolumeWeightService.Line::item).toList();
		List<String> rooms = run.ai() == null ? List.of() : run.ai().rooms();
		AiResultParser.VideoState state = run.ai() == null || run.ai().state() == null ? AiResultParser.VideoState.NONE
				: run.ai().state();
		List<String> out = new ArrayList<>();
		for (HouseholdCheck.Finding f : HouseholdCheck.check(items, rooms, state).findings()) {
			if (f.question() != null && !f.question().isBlank() && !out.contains(f.question())) {
				out.add(f.question());
			}
		}
		return List.copyOf(out);
	}
}
