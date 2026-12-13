package com.codemove.web.user;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import com.codemove.common.address.AddressSearch;
import com.codemove.common.code.CodeService;
import com.codemove.member.LoginMember;
import com.codemove.request.CustomerVideoAnalysis;
import com.codemove.videoanalysis.AnalysisOutcomePolicy;
import com.codemove.request.ItemCatalog;
import com.codemove.request.MoveRequestService;
import com.codemove.request.PriceCalculator;
import com.codemove.request.QuoteForm;
import com.codemove.request.QuoteProperties;
import com.codemove.request.QuoteSession;
import com.codemove.request.VideoAnalyzer;
import com.codemove.request.VideoStorage;
import com.codemove.schedule.AvailabilityService;
import com.codemove.schedule.MonthAvailability;

import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 이사 견적 (SCR-U-003~010).
 * 6단계 화면은 quote.js 가 진행하고, 서버는 영상 저장 · AI 분석 · 주소 검색 · 날짜 휴무/마감 · 예상 금액 · 요청 제출을 맡는다.
 * 영상과 분석 결과는 요청을 낼 때까지 세션(QuoteSession)에 둔다. ?step=1~6&state= 캡처 상태는 그대로 동작.
 */
@Slf4j
@Controller
@RequiredArgsConstructor
public class QuoteController {

	private final ItemCatalog catalog;
	private final VideoStorage videoStorage;
	private final VideoAnalyzer videoAnalyzer;
	private final AddressSearch addressSearch;
	private final AvailabilityService availabilityService;
	private final MoveRequestService requestService;
	private final CodeService codeService;
	private final QuoteProperties props;
	/** 영상 파일 한도(MB) · 넘을 때 안내는 영상 분석 설정과 같게 */
	private final com.codemove.videoanalysis.VideoAnalysisProperties videoLimits;
	private final CustomerVideoAnalysis customerAnalysis;

	@GetMapping("/quote")
	public String quote(Model model, HttpSession session) {
		model.addAttribute("pickable", catalog.pickable());
		model.addAttribute("catalog", catalog.forScript());
		model.addAttribute("today", LocalDate.now().toString());
		// 견적 요청 · 확정은 이사 N일 전까지 → 달력은 이 날짜부터 고를 수 있다
		model.addAttribute("earliest", availabilityService.earliestMoveDate().toString());
		model.addAttribute("maxVideoMb", videoLimits.maxVideoMb());
		model.addAttribute("videoTypes", String.join(",", videoLimits.allowedExtensions().stream().map(e -> "." + e).toList()));
		// 분석 중 화면을 떠났다 돌아오면(알림 링크) 2단계 분석 화면부터 이어서
		QuoteSession current = (QuoteSession) session.getAttribute(QuoteSession.KEY);
		model.addAttribute("resumeVideo", current != null && current.analysisId() != null ? current.videoName() : null);
		return "user/quote/index";
	}

	@GetMapping("/quote/complete")
	public String complete() {
		return "user/quote/complete";
	}

	/** 1단계: 영상 저장 (다른 영상으로 바꾸면 이전 파일과 분석 결과는 버린다) */
	@PostMapping("/quote/video")
	@ResponseBody
	public ResponseEntity<Map<String, Object>> uploadVideo(@RequestParam("video") MultipartFile video, HttpSession session) {
		String type = video.getContentType();
		if (video.isEmpty() || type == null || !type.startsWith("video/")) {
			return fail(HttpStatus.BAD_REQUEST, "동영상 파일을 선택해 주세요.");
		}
		// AI 분석이 받는 형식(mp4 · mov · webm)과 같게: 휴대폰 기본 형식(아이폰 mov · 안드로이드 mp4)
		String original = video.getOriginalFilename() == null ? "" : video.getOriginalFilename().toLowerCase(java.util.Locale.ROOT);
		String ext = original.contains(".") ? original.substring(original.lastIndexOf('.') + 1) : "";
		if (!videoLimits.allowedExtensions().contains(ext)) {
			return fail(HttpStatus.BAD_REQUEST, "휴대폰으로 찍은 동영상 파일을 올려 주세요.");
		}
		if (video.getSize() > videoLimits.maxVideoMb() * 1024L * 1024L) {
			return fail(HttpStatus.BAD_REQUEST, com.codemove.videoanalysis.VideoAnalysisService.tooLargeMessage(videoLimits.maxVideoMb()));
		}
		String name = video.getOriginalFilename() == null ? "video" : Path.of(video.getOriginalFilename()).getFileName().toString();
		if (name.length() > 200) {
			name = name.substring(name.length() - 200);
		}
		Path saved;
		try {
			saved = videoStorage.save(video.getInputStream(), name);
		} catch (IOException e) {
			log.warn("영상 저장 실패", e);
			return fail(HttpStatus.INTERNAL_SERVER_ERROR, "영상을 올리지 못했어요. 다시 시도해 주세요.");
		}
		QuoteSession previous = (QuoteSession) session.getAttribute(QuoteSession.KEY);
		if (previous != null) {
			videoStorage.delete(previous.videoPath());
		}
		session.setAttribute(QuoteSession.KEY, QuoteSession.uploaded(name, saved.toString(), previous));
		return ResponseEntity.ok(Map.of("fileName", name));
	}

	/**
	 * 2단계: AI 분석 시작.
	 * Gemini 키가 있으면 뒤에서 분석을 돌리고 {state: RUNNING} → 화면이 GET /quote/analyze/status 로 묻는다 (몇 분 걸림, 떠나도 됨).
	 * 이미 시작한 분석이 있으면(화면을 떠났다 돌아옴) 새로 시작하지 않고 그 상태를 준다. again=true: 다시 분석(같은 영상).
	 * 키가 없으면 VideoAnalyzer(더미)로 바로 품목을 준다.
	 */
	@PostMapping("/quote/analyze")
	@ResponseBody
	public ResponseEntity<Map<String, Object>> analyze(@RequestParam(defaultValue = "false") boolean again, HttpSession session) {
		QuoteSession current = (QuoteSession) session.getAttribute(QuoteSession.KEY);
		if (current == null) {
			return fail(HttpStatus.BAD_REQUEST, "영상을 먼저 올려 주세요.");
		}
		if (!customerAnalysis.enabled()) {
			long started = System.currentTimeMillis();
			List<VideoAnalyzer.Detected> detected = videoAnalyzer.analyze(Path.of(current.videoPath()));
			int seconds = (int) Math.max(1, (System.currentTimeMillis() - started + 999) / 1000);
			session.setAttribute(QuoteSession.KEY, current.analyzed(detected, seconds));
			return ResponseEntity.ok(Map.of("state", "DONE", "items", itemsJson(detected)));
		}
		if (current.analysisId() != null && !again) {
			return analysisStatus(session);
		}
		LoginMember member = (LoginMember) session.getAttribute(HomeController.LOGIN_KEY);
		try {
			String id = customerAnalysis.start(member == null ? null : member.memberId(), Path.of(current.videoPath()),
					current.videoName());
			session.setAttribute(QuoteSession.KEY, current.started(id));
		} catch (IllegalArgumentException e) {
			return fail(HttpStatus.BAD_REQUEST, e.getMessage());
		}
		return analysisStatus(session);
	}

	/** 2단계: 분석 상태. RUNNING(elapsedSec) · DONE(items, outcome, questions) · FAILED(outcome) · MISSING */
	@GetMapping("/quote/analyze/status")
	@ResponseBody
	public ResponseEntity<Map<String, Object>> analysisStatus(HttpSession session) {
		QuoteSession current = (QuoteSession) session.getAttribute(QuoteSession.KEY);
		if (current == null || current.analysisId() == null) {
			return fail(HttpStatus.BAD_REQUEST, "영상을 먼저 올려 주세요.");
		}
		CustomerVideoAnalysis.View v = customerAnalysis.status(current.analysisId(), current.attempts());
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("state", v.state());
		body.put("videoName", current.videoName());
		if (v.elapsedSec() != null) {
			body.put("elapsedSec", v.elapsedSec());
		}
		if ("DONE".equals(v.state())) {
			if (current.detected() == null) {
				session.setAttribute(QuoteSession.KEY, current.analyzed(v.detected(), v.seconds() == null ? 0 : v.seconds()));
			}
			body.put("items", itemsJson(v.detected()));
			body.put("questions", v.questions());
		}
		if (v.outcome() != null) {
			AnalysisOutcomePolicy.Outcome o = v.outcome();
			Map<String, Object> outcome = new LinkedHashMap<>();
			outcome.put("type", o.type().name());
			outcome.put("title", o.title());
			outcome.put("message", o.message());
			outcome.put("tips", o.tips());
			outcome.put("actions", o.actions());
			outcome.put("attemptsLeft", o.attemptsLeft());
			body.put("outcome", outcome);
		}
		return ResponseEntity.ok(body);
	}

	/** 품목 이름·크기는 화면 표시명으로, aiIndex 는 제출 때 신뢰도를 찾는 순번 */
	private List<Map<String, Object>> itemsJson(List<VideoAnalyzer.Detected> detected) {
		List<Map<String, Object>> items = new java.util.ArrayList<>();
		for (int i = 0; i < detected.size(); i++) {
			VideoAnalyzer.Detected d = detected.get(i);
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("name", d.name());
			item.put("size", codeService.userName("ITEM_SIZE", d.sizeCode()));
			item.put("count", d.quantity());
			item.put("review", d.confidence() < props.reviewConfidence());
			item.put("aiIndex", i);
			items.add(item);
		}
		return items;
	}

	/** 4단계: 주소 검색 */
	@GetMapping("/quote/address")
	@ResponseBody
	public List<AddressSearch.Address> address(@RequestParam(defaultValue = "") String q) {
		return addressSearch.search(q);
	}

	/** 5단계: 달 단위 휴무 · 마감 · 공휴일 (month=yyyy-MM) */
	@GetMapping("/quote/calendar")
	@ResponseBody
	public ResponseEntity<Object> calendar(@RequestParam String month) {
		try {
			MonthAvailability m = availabilityService.month(YearMonth.parse(month));
			return ResponseEntity.ok(Map.of("closed", m.closed(), "full", m.full(), "holidays", m.holidays()));
		} catch (DateTimeParseException e) {
			return ResponseEntity.badRequest().build();
		}
	}

	/** 6단계: 예상 금액 (최소~최대) · 짐 톤 · 트럭 구성 · 예상 거리(km, 모르면 null) · 날짜 할증 */
	@PostMapping("/quote/estimate")
	@ResponseBody
	public ResponseEntity<Map<String, Object>> estimate(@RequestBody QuoteForm form, HttpSession session) {
		try {
			MoveRequestService.Calculation calc = requestService.calculate(form,
					(QuoteSession) session.getAttribute(QuoteSession.KEY));
			PriceCalculator.Estimate e = calc.estimate();
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("amount", e.amount());
			body.put("min", e.min());
			body.put("max", e.max());
			body.put("count", calc.count());
			body.put("cbm", calc.cbm());
			body.put("ton", e.ton());
			body.put("trucks", e.trucks());
			body.put("km", e.km());
			body.put("surcharge", e.surcharge());
			body.put("surchargePercent", e.surchargePercent());
			return ResponseEntity.ok(body);
		} catch (IllegalArgumentException e) {
			return fail(HttpStatus.BAD_REQUEST, e.getMessage());
		}
	}

	/** 견적 요청 제출 → 견적 요청 완료 */
	@PostMapping("/quote")
	@ResponseBody
	public ResponseEntity<Map<String, Object>> submit(@RequestBody QuoteForm form, HttpSession session) {
		LoginMember member = (LoginMember) session.getAttribute(HomeController.LOGIN_KEY);
		try {
			requestService.submit(member, form, (QuoteSession) session.getAttribute(QuoteSession.KEY));
		} catch (IllegalArgumentException e) {
			return fail(HttpStatus.BAD_REQUEST, e.getMessage());
		}
		session.removeAttribute(QuoteSession.KEY);
		return ResponseEntity.ok(Map.of("redirect", "/quote/complete"));
	}

	private static ResponseEntity<Map<String, Object>> fail(HttpStatus status, String message) {
		return ResponseEntity.status(status).body(Map.of("message", message));
	}
}
