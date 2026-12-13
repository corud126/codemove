package com.codemove.request;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.codemove.common.holiday.HolidayProvider;
import com.codemove.common.holiday.LunarDay;
import com.codemove.videoanalysis.CsvReader;

import lombok.extern.slf4j.Slf4j;

/**
 * 요금표 (codemove.quote.fee-dir 폴더의 기본요금 · 거리요금 · 날짜할증 · 견적규칙 CSV, git 제외).
 * 기본요금: 짐 톤 × 포장 방식 최소~최대. 표에 없는 톤은 앞뒤 값으로 비례, 표보다 작으면 가장 작은 톤 값, 크면 가장 큰 톤 값 × 톤 비율.
 * 보관이사(03)는 포장(04) × 보관배수 최소~최대 (하루 보관료는 일수를 알 수 없어 관리자가 더함).
 * 거리요금: 톤별 50km 구간 추가 금액, 끝이 빈 구간은 시작km 넘는 만큼 km당 단가. 톤 사이는 기본요금과 같은 방식.
 * 날짜할증: 손 없는 날 · 주말 · 공휴일 · 월말(마지막 3일) · 손 없는 날 주말 중 해당하는 가장 큰 비율.
 * 폴더가 없거나 읽지 못하면 ready() = false → PriceCalculator 가 예전 임시 단가로 계산한다.
 */
@Slf4j
@Component
public class FeeTable {

	static final String PACK_STORAGE = "03";
	static final String PACK_FULL = "04";
	private static final int MONTH_END_DAYS = 3;

	public record Range(long min, long max) {
	}

	public record Surcharge(String name, int percent) {
		static final Surcharge NONE = new Surcharge(null, 0);
	}

	private record Band(double startKm, Double endKm, long amount, long perKm) {
	}

	/** 포장 방식 코드 → (톤 → 최소~최대) */
	private final Map<String, TreeMap<BigDecimal, Range>> base;
	/** 톤 → 구간 */
	private final TreeMap<BigDecimal, List<Band>> distance;
	/** 할증 코드 → (이름, 비율) */
	private final Map<String, Surcharge> surcharges;
	private final BigDecimal storageMin;
	private final BigDecimal storageMax;
	private final HolidayProvider holidays;
	private final String error;

	@Autowired
	public FeeTable(@Value("${codemove.quote.fee-dir:}") String dir, HolidayProvider holidays) {
		this(load(dir), holidays);
	}

	FeeTable(Map<String, String> files, HolidayProvider holidays) {
		this.holidays = holidays;
		Map<String, TreeMap<BigDecimal, Range>> b = new HashMap<>();
		TreeMap<BigDecimal, List<Band>> d = new TreeMap<>();
		Map<String, Surcharge> s = new HashMap<>();
		BigDecimal sMin = new BigDecimal("1.5");
		BigDecimal sMax = new BigDecimal("2.0");
		String problem = files.get("error");
		if (problem == null) {
			try {
				for (Map<String, String> r : rows(files.get("기본요금.csv"))) {
					b.computeIfAbsent(r.get("포장방식코드"), k -> new TreeMap<>()).put(new BigDecimal(r.get("톤")),
							new Range(Long.parseLong(r.get("기본요금")), Long.parseLong(r.get("기본요금상한"))));
				}
				for (Map<String, String> r : rows(files.get("거리요금.csv"))) {
					String end = r.get("끝km");
					String perKm = r.get("초과km당단가");
					d.computeIfAbsent(new BigDecimal(r.get("톤")), k -> new ArrayList<>()).add(new Band(Double.parseDouble(r.get("시작km")),
							end == null || end.isBlank() ? null : Double.valueOf(end), Long.parseLong(r.get("추가금액")),
							perKm == null || perKm.isBlank() ? 0 : Long.parseLong(perKm)));
				}
				for (Map<String, String> r : rows(files.get("날짜할증.csv"))) {
					s.put(r.get("할증코드"), new Surcharge(r.get("할증명"), Integer.parseInt(r.get("할증률%"))));
				}
				for (Map<String, String> r : rows(files.get("견적규칙.csv"))) {
					if ("보관배수최소".equals(r.get("항목"))) {
						sMin = new BigDecimal(r.get("값"));
					} else if ("보관배수최대".equals(r.get("항목"))) {
						sMax = new BigDecimal(r.get("값"));
					}
				}
				if (b.isEmpty()) {
					problem = "기본요금이 비어 있어요";
				}
			} catch (RuntimeException e) {
				log.warn("요금표 읽기 실패", e);
				problem = "요금표를 읽지 못했어요: " + e.getMessage();
			}
		}
		this.base = b;
		this.distance = d;
		this.surcharges = s;
		this.storageMin = sMin;
		this.storageMax = sMax;
		this.error = problem;
	}

	public boolean ready() {
		return error == null;
	}

	public String error() {
		return error;
	}

	/** 기본요금 최소~최대. 그 포장 방식이 표에 없으면 null */
	public Range base(BigDecimal ton, String packCode) {
		boolean storage = PACK_STORAGE.equals(packCode);
		TreeMap<BigDecimal, Range> table = base.get(storage ? PACK_FULL : packCode);
		if (table == null || table.isEmpty() || ton == null) {
			return null;
		}
		double min = interpolate(table, ton, r -> r.min());
		double max = interpolate(table, ton, r -> r.max());
		if (storage) {
			min *= storageMin.doubleValue();
			max *= storageMax.doubleValue();
		}
		return new Range(Math.round(min), Math.round(max));
	}

	/** 거리 추가 금액 (km 를 모르면 0) */
	public long distance(BigDecimal ton, Double km) {
		if (km == null || ton == null || distance.isEmpty()) {
			return 0;
		}
		TreeMap<BigDecimal, Range> byTon = new TreeMap<>();
		distance.forEach((t, bands) -> {
			long fee = distanceAt(bands, km);
			byTon.put(t, new Range(fee, fee));
		});
		return Math.round(interpolate(byTon, ton, Range::min));
	}

	private static long distanceAt(List<Band> bands, double km) {
		for (Band b : bands) {
			if (km >= b.startKm() && (b.endKm() == null || km < b.endKm())) {
				return b.amount() + (b.endKm() == null ? Math.round((km - b.startKm()) * b.perKm()) : 0);
			}
		}
		return 0;
	}

	/** 그날 붙는 할증 중 가장 큰 것 (날짜를 모르면 없음) */
	public Surcharge surcharge(LocalDate date) {
		if (date == null) {
			return Surcharge.NONE;
		}
		boolean noMove = LunarDay.isNoMoveDay(date);
		boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
		List<String> codes = new ArrayList<>();
		if (noMove) {
			codes.add("01");
		}
		if (weekend) {
			codes.add("02");
		}
		if (holidays != null && holidays.isHoliday(date)) {
			codes.add("03");
		}
		if (date.getDayOfMonth() > date.lengthOfMonth() - MONTH_END_DAYS) {
			codes.add("04");
		}
		if (noMove && weekend) {
			codes.add("05");
		}
		return codes.stream().map(surcharges::get).filter(s -> s != null)
				.max((a, b) -> Integer.compare(a.percent(), b.percent())).orElse(Surcharge.NONE);
	}

	/** 표의 톤 사이는 비례, 작으면 첫 값, 크면 마지막 값 × 톤 비율 */
	static double interpolate(TreeMap<BigDecimal, Range> table, BigDecimal ton, java.util.function.ToLongFunction<Range> value) {
		BigDecimal lo = table.floorKey(ton);
		BigDecimal hi = table.ceilingKey(ton);
		if (lo == null) {
			return value.applyAsLong(table.firstEntry().getValue());
		}
		if (hi == null) {
			return value.applyAsLong(table.lastEntry().getValue()) * ton.doubleValue() / lo.doubleValue();
		}
		if (lo.compareTo(hi) == 0) {
			return value.applyAsLong(table.get(lo));
		}
		double a = value.applyAsLong(table.get(lo));
		double b = value.applyAsLong(table.get(hi));
		double ratio = ton.subtract(lo).divide(hi.subtract(lo), 6, RoundingMode.HALF_UP).doubleValue();
		return a + (b - a) * ratio;
	}

	/** 머리줄 이름 → 값 (빈 줄 · 첫 칸이 빈 줄은 건너뜀) */
	private static List<Map<String, String>> rows(String text) {
		if (text == null) {
			throw new IllegalArgumentException("파일이 없어요");
		}
		List<List<String>> all = CsvReader.read(text);
		List<String> header = all.get(0).stream().map(String::trim).toList();
		Predicate<List<String>> filled = r -> !r.isEmpty() && !r.get(0).isBlank();
		List<Map<String, String>> out = new ArrayList<>();
		for (List<String> r : all.subList(1, all.size())) {
			if (!filled.test(r)) {
				continue;
			}
			Map<String, String> m = new HashMap<>();
			for (int i = 0; i < header.size() && i < r.size(); i++) {
				m.put(header.get(i), r.get(i).trim());
			}
			out.add(m);
		}
		return out;
	}

	private static Map<String, String> load(String dir) {
		Map<String, String> files = new HashMap<>();
		if (dir == null || dir.isBlank()) {
			files.put("error", "요금표 폴더(codemove.quote.fee-dir)가 설정되지 않았어요");
			return files;
		}
		for (String name : List.of("기본요금.csv", "거리요금.csv", "날짜할증.csv", "견적규칙.csv")) {
			Path p = Path.of(dir.trim(), name);
			try {
				files.put(name, Files.readString(p, StandardCharsets.UTF_8));
			} catch (IOException e) {
				log.warn("요금표 파일 없음: {}", p);
				files.put("error", "요금표 파일을 읽지 못했어요: " + name);
				return files;
			}
		}
		return files;
	}
}
