package com.codemove.quote;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import com.codemove.videoanalysis.GeminiVideoClient;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * 수기 견적서 사진 읽기 (Gemini). 사진 → 정해진 JSON → SheetForm (확인 · 수정 화면 값).
 * - 종이 양식은 방별로 품목을 적지만 디지털 견적서는 분류(전자기기 · 가구 · 생활용품 · 기타)별 칸이라 분류로 다시 묶는다.
 * - 대표님 표기법(X 버림 · "5-" 최소 · "/" 1개 · 팬트리 칸 수 = 바구니)은 프롬프트(resources/quote/sheet-prompt.txt)에 있다.
 * - 버리는 품목(X)은 품목에 넣지 않고 비고에 남긴다. 옵션은 이름으로 10종(QUOTE_OPTION)에 맞추고, 그 밖의 것은 비고로.
 * - 형식이 맞지 않는 값(날짜 · 수량 · 금액 · 작업 시각)은 비워 두고 비고에 "확인" 으로 남긴다 → 확인 · 수정 화면에서 저장이 막히지 않게.
 * 키가 없거나 호출이 실패하면 null → 관리자가 직접 입력 (BlankSheetReader 와 같은 동작).
 */
@Slf4j
@Primary
@Component
public class GeminiSheetReader implements SheetReader {

	/** 디지털 견적서 옵션 순서 (공통코드 QUOTE_OPTION 01~10) */
	static final List<String> OPTION_NAMES = List.of("피아노", "돌침대", "조립장", "벽걸이TV", "홈씨어터", "수작업", "안마의자", "에어컨",
			"삼성그랑데", "LG워시타워");
	static final List<String> CATEGORIES = List.of("전자기기", "가구", "생활용품", "기타");
	/** 작업 방식 (공통코드 PACK_TYPE 이름) */
	static final Set<String> PACK_TYPES = Set.of("일반", "반포장", "보관", "포장");
	static final Set<String> WORK_TIMES = Set.of("08:00", "10:00", "13:00", "15:00", "17:00");
	private static final Pattern DATE = Pattern.compile("(\\d{2})\\.(\\d{1,2})\\.(\\d{1,2})");
	private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2})");
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Map<String, String> MIME = Map.of("jpg", "image/jpeg", "jpeg", "image/jpeg", "png", "image/png", "webp",
			"image/webp", "heic", "image/heic", "heif", "image/heif");

	private final GeminiVideoClient gemini;
	private final String prompt;

	public GeminiSheetReader(GeminiVideoClient gemini) {
		this.gemini = gemini;
		this.prompt = load();
	}

	@Override
	public SheetForm read(Path photo) {
		if (!gemini.enabled()) {
			return null;
		}
		String name = photo.getFileName().toString();
		String ext = name.lastIndexOf('.') < 0 ? "" : name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
		String mime = MIME.get(ext);
		if (mime == null) {
			return null;
		}
		try {
			GeminiVideoClient.Response res = gemini.analyze(photo, mime, prompt, null, null, false, schema());
			log.info("견적서 사진 읽기 {} · 토큰 {} · {}ms", name, res.usage() == null ? "-" : res.usage().totalTokens(), res.apiMs());
			return toForm(res.text());
		} catch (GeminiVideoClient.GeminiException e) {
			log.warn("견적서 사진 읽기 실패 {}: {}", name, e.getMessage());
			return null;
		}
	}

	/** AI 응답 JSON → 확인 · 수정 화면 값. 읽지 못하면 null */
	static SheetForm toForm(String raw) {
		Map<?, ?> r;
		try {
			Object v = JSON.readValue(raw == null ? "" : raw.trim(), Object.class);
			if (!(v instanceof Map<?, ?> m)) {
				return null;
			}
			r = m;
		} catch (RuntimeException e) {
			return null;
		}
		List<String> notes = new ArrayList<>();
		// 품목: 분류별 칸으로 다시 묶기, 버리는 것은 비고로
		List<List<String[]>> columns = new ArrayList<>();
		CATEGORIES.forEach(c -> columns.add(new ArrayList<>()));
		List<String> discarded = new ArrayList<>();
		List<String> review = new ArrayList<>();
		for (Map<?, ?> it : maps(r.get("items"))) {
			String itemName = cut(text(it.get("name")), 50);
			if (itemName.isEmpty()) {
				continue;
			}
			int qty = Math.max(1, Math.min(999, integer(it.get("quantity"), 1)));
			String unit = text(it.get("unit"));
			unit = unit.isEmpty() || unit.length() > 5 || unit.matches(".*\\d.*") ? "개" : unit;
			String mark = text(it.get("mark"));
			String note = text(it.get("note"));
			if ("버림".equals(mark)) {
				discarded.add(itemName + (qty > 1 ? " " + qty + unit : ""));
				continue;
			}
			if (Boolean.TRUE.equals(it.get("needs_review")) || "확인필요".equals(mark)) {
				review.add(itemName + (note.isEmpty() ? "" : "(" + note + ")"));
			} else if (!note.isEmpty()) {
				review.add(itemName + ": " + note);
			}
			int col = CATEGORIES.indexOf(text(it.get("category")));
			columns.get(col < 0 ? 3 : col).add(new String[] { itemName, qty + unit });
		}
		int rows = columns.stream().mapToInt(List::size).max().orElse(0);
		List<List<String>> items = new ArrayList<>();
		for (int i = 0; i < rows; i++) {
			List<String> row = new ArrayList<>();
			for (List<String[]> c : columns) {
				row.add(i < c.size() ? c.get(i)[0] : "");
				row.add(i < c.size() ? c.get(i)[1] : "");
			}
			items.add(row);
		}
		// 옵션: 이름으로 디지털 순서에 맞추고, 자리가 없는 것은 비고로
		List<SheetForm.OptionForm> options = new ArrayList<>();
		OPTION_NAMES.forEach(o -> options.add(new SheetForm.OptionForm(false, false, "")));
		for (Map<?, ?> o : maps(r.get("options"))) {
			String optionName = text(o.get("name")).replace(" ", "");
			boolean on1 = Boolean.TRUE.equals(o.get("choice1"));
			boolean on2 = Boolean.TRUE.equals(o.get("choice2"));
			String cost = money(o.get("cost"));
			int idx = OPTION_NAMES.indexOf(optionName);
			if (idx < 0) {
				if (on1 || on2 || !cost.isEmpty()) {
					notes.add("옵션 " + optionName + (cost.isEmpty() ? "" : " " + cost + "원"));
				}
				continue;
			}
			options.set(idx, new SheetForm.OptionForm(on1, on2, cost));
		}
		// 사다리차 · 승강기 · 계단 (출발 · 도착)
		Map<?, ?> t = r.get("transports") instanceof Map<?, ?> m ? m : Map.of();
		List<SheetForm.TransportForm> transports = List.of(
				new SheetForm.TransportForm(Boolean.TRUE.equals(t.get("ladder_from")), Boolean.TRUE.equals(t.get("ladder_to"))),
				new SheetForm.TransportForm(Boolean.TRUE.equals(t.get("elevator_from")), Boolean.TRUE.equals(t.get("elevator_to"))),
				new SheetForm.TransportForm(Boolean.TRUE.equals(t.get("stairs_from")), Boolean.TRUE.equals(t.get("stairs_to"))));
		String work = text(r.get("work_method"));
		if (!work.isEmpty() && !PACK_TYPES.contains(work)) {
			notes.add("작업내용 " + work);
			work = "";
		}
		// 날짜 · 작업 시각 (작업 시각은 정해진 시각만, 아니면 비고)
		String moveDate = date(r.get("move_date"));
		String time = time(r.get("move_time"));
		if (!time.isEmpty() && !moveDate.isEmpty()) {
			if (WORK_TIMES.contains(time)) {
				moveDate = moveDate + " " + time;
			} else {
				notes.add("포장 시각 " + time);
			}
		}
		String ton = text(r.get("volume_ton")).replaceAll("[^0-9.]", "");
		if (!text(r.get("truck_note")).isEmpty()) {
			notes.add("트럭 " + text(r.get("truck_note")));
			// 대표님 표기: 이사물량 칸에 차 대수("2")를 쓰고 옆에 "5톤 1대 1톤 1대"를 적기도 함 → 트럭 톤 합계를 이사물량으로
			String sum = truckTons(text(r.get("truck_note")));
			if (sum != null && !sum.equals(ton)) {
				if (!ton.isEmpty()) {
					notes.add("이사물량 칸 \"" + ton + "\" → 트럭 합계 " + sum + "톤");
				}
				ton = sum;
			}
		}
		String moving = money(r.get("moving_cost"));
		String total = money(r.get("total_cost"));
		if (moving.isEmpty() && !total.isEmpty()) {
			moving = total;
			notes.add("이사비용 칸은 총비용 " + total + "원 기준");
		}
		if (!discarded.isEmpty()) {
			notes.add("버림(X): " + String.join(", ", discarded));
		}
		if (!review.isEmpty()) {
			notes.add("확인: " + String.join(", ", review));
		}
		Set<String> unreadable = new LinkedHashSet<>();
		for (Object u : r.get("unreadable") instanceof List<?> l ? l : List.of()) {
			if (!text(u).isEmpty()) {
				unreadable.add(text(u));
			}
		}
		if (!unreadable.isEmpty()) {
			notes.add("읽지 못한 칸: " + String.join(", ", unreadable));
		}
		if (!text(r.get("note")).isEmpty()) {
			notes.add(text(r.get("note")));
		}
		return new SheetForm(null, cut(text(r.get("customer")), 50), cut(text(r.get("phone")), 20), date(r.get("estimate_date")),
				cut(text(r.get("origin")), 200), moveDate, cut(text(r.get("destination")), 200), date(r.get("transport_date")), items,
				options, work.isEmpty() ? null : work, transports, ton.isEmpty() ? null : ton + "톤", cut(String.join(" / ", notes), 1000),
				moving, digits(r.get("from_ladder_floor"), 3), money(r.get("from_ladder_cost")), digits(r.get("to_ladder_floor"), 3),
				money(r.get("to_ladder_cost")));
	}

	/** Gemini responseSchema */
	static Map<String, Object> schema() {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("room", str());
		item.put("name", str());
		item.put("quantity", Map.of("type", "INTEGER"));
		item.put("unit", str());
		item.put("category", Map.of("type", "STRING", "enum", CATEGORIES));
		item.put("mark", Map.of("type", "STRING", "enum", List.of("가져감", "버림", "확인필요")));
		item.put("note", str());
		item.put("needs_review", Map.of("type", "BOOLEAN"));
		Map<String, Object> option = new LinkedHashMap<>();
		option.put("name", Map.of("type", "STRING", "enum",
				List.of("피아노", "돌침대", "조립장", "벽걸이TV", "수작업", "안마의자", "삼성그랑데", "LG워시타워", "에어컨", "홈씨어터")));
		option.put("choice1", Map.of("type", "BOOLEAN"));
		option.put("choice2", Map.of("type", "BOOLEAN"));
		option.put("cost", str());
		Map<String, Object> transports = new LinkedHashMap<>();
		for (String k : List.of("ladder_from", "ladder_to", "elevator_from", "elevator_to", "stairs_from", "stairs_to")) {
			transports.put(k, Map.of("type", "BOOLEAN"));
		}
		Map<String, Object> root = new LinkedHashMap<>();
		for (String k : List.of("customer", "phone", "origin", "destination", "estimate_date", "move_date", "move_time", "transport_date",
				"volume_ton", "truck_note", "moving_cost", "total_cost", "from_ladder_floor", "from_ladder_cost", "to_ladder_floor",
				"to_ladder_cost", "note")) {
			root.put(k, str());
		}
		// 체크가 없으면 빼고 답한다 (빈 문자열은 enum 값으로 쓰지 않음)
		root.put("work_method", Map.of("type", "STRING", "enum", List.of("고급", "포장", "반포장", "일반", "보관")));
		root.put("items", Map.of("type", "ARRAY", "items", obj(item, List.of("name", "quantity", "category", "mark"))));
		root.put("options", Map.of("type", "ARRAY", "items", obj(option, List.of("name"))));
		root.put("transports", obj(transports, List.of()));
		root.put("unreadable", Map.of("type", "ARRAY", "items", str()));
		// 칸을 빼먹지 않게 주요 칸은 필수 (읽을 수 없으면 빈 문자열 + unreadable). 12-07 실험: 필수가 아니면 AI 가 출발지 · 날짜 · 금액을 통째로 빼먹음
		return obj(root, List.of("customer", "phone", "origin", "destination", "estimate_date", "move_date", "move_time", "transport_date",
				"volume_ton", "truck_note", "moving_cost", "total_cost", "from_ladder_floor", "from_ladder_cost", "to_ladder_floor",
				"to_ladder_cost", "note", "items", "options", "transports", "unreadable"));
	}

	private static Map<String, Object> obj(Map<String, Object> props, List<String> required) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("type", "OBJECT");
		m.put("properties", props);
		if (!required.isEmpty()) {
			m.put("required", required);
		}
		return m;
	}

	private static Map<String, Object> str() {
		return Map.of("type", "STRING");
	}

	private static final Pattern TRUCK = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*톤\\s*(\\d+)?\\s*대?");

	/** "5톤 1대 1톤 1대" → "6", "2.5톤 2대" → "5". 트럭 구성이 없으면 null */
	static String truckTons(String note) {
		Matcher m = TRUCK.matcher(note == null ? "" : note);
		java.math.BigDecimal sum = java.math.BigDecimal.ZERO;
		boolean found = false;
		while (m.find()) {
			int count = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
			sum = sum.add(new java.math.BigDecimal(m.group(1)).multiply(java.math.BigDecimal.valueOf(count)));
			found = true;
		}
		return found ? sum.stripTrailingZeros().toPlainString() : null;
	}

	/** YY.MM.DD 로 맞춤 (26.6.5 → 26.06.05), 아니면 빈 값 */
	static String date(Object value) {
		Matcher m = DATE.matcher(text(value));
		if (!m.find()) {
			return "";
		}
		int month = Integer.parseInt(m.group(2));
		int day = Integer.parseInt(m.group(3));
		if (month < 1 || month > 12 || day < 1 || day > 31) {
			return "";
		}
		return String.format("%s.%02d.%02d", m.group(1), month, day);
	}

	static String time(Object value) {
		Matcher m = TIME.matcher(text(value));
		return m.find() ? String.format("%02d:%s", Integer.parseInt(m.group(1)), m.group(2)) : "";
	}

	private static final Pattern MAN = Pattern.compile("([\\d,.]+)\\s*만\\s*(\\d*)");

	/** 금액: 원 단위 숫자 ("220만원" → 2200000, "1,500,000" → 1500000). 10자리 넘거나 읽을 수 없으면 빈 값 */
	static String money(Object value) {
		String s = text(value);
		Matcher m = MAN.matcher(s);
		if (m.find()) {
			try {
				long won = new java.math.BigDecimal(m.group(1).replace(",", "")).multiply(java.math.BigDecimal.valueOf(10_000)).longValue()
						+ (m.group(2).isEmpty() ? 0 : Long.parseLong(m.group(2)));
				return String.valueOf(won).length() > 10 ? "" : String.valueOf(won);
			} catch (NumberFormatException e) {
				return "";
			}
		}
		String d = s.replaceAll("\\D", "");
		return d.length() > 10 ? "" : d;
	}

	private static String digits(Object value, int max) {
		String d = text(value).replaceAll("\\D", "");
		return d.length() > max ? "" : d;
	}

	private static int integer(Object value, int fallback) {
		if (value instanceof Number n) {
			return n.intValue();
		}
		try {
			return Integer.parseInt(text(value).replaceAll("\\D", ""));
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static List<Map<?, ?>> maps(Object value) {
		List<Map<?, ?>> out = new ArrayList<>();
		if (value instanceof List<?> l) {
			l.forEach(x -> {
				if (x instanceof Map<?, ?> m) {
					out.add(m);
				}
			});
		}
		return out;
	}

	private static String text(Object value) {
		return value == null ? "" : String.valueOf(value).trim();
	}

	private static String cut(String s, int max) {
		return s.length() > max ? s.substring(0, max) : s;
	}

	private static String load() {
		try (InputStream in = GeminiSheetReader.class.getResourceAsStream("/quote/sheet-prompt.txt")) {
			if (in == null) {
				throw new IllegalStateException("quote/sheet-prompt.txt 가 없어요");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
