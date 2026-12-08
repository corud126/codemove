package com.codemove.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.codemove.common.address.MoveDistance;
import com.codemove.common.holiday.LunarDay;

/** 요금표 계산 (기타/요금표 와 같은 형식 · 값 일부) */
class FeeTableTest {

	static final String BASE = """
			\uFEFF톤,포장방식코드,포장방식,기본요금,기본요금상한,작업인원,근거
			1.0,01,일반,120000,150000,1,"근거, 쉼표 포함"
			1.0,04,포장,500000,600000,1,
			2.5,01,일반,200000,250000,2,
			5.0,01,일반,350000,400000,2,
			""";
	static final String DISTANCE = """
			톤,시작km,끝km,추가금액,초과km당단가,근거
			1.0,0,50,0,0,
			1.0,50,100,150000,0,
			1.0,100,150,300000,0,
			1.0,150,200,450000,0,
			1.0,200,,450000,3000,
			5.0,0,50,0,0,
			5.0,50,100,300000,0,
			5.0,100,150,600000,0,
			5.0,150,200,900000,0,
			5.0,200,,900000,6000,
			""";
	static final String DATE = """
			할증코드,할증명,판정방법,할증률%,근거
			01,손 없는 날,음력,20,
			02,주말,토일,10,
			03,공휴일,공휴일,10,
			04,월말,마지막 3일,10,
			05,손 없는 날 주말,둘 다,30,
			""";
	static final String RULES = """
			항목,값,근거
			적재계수,2.0,
			보관배수최소,1.5,
			보관배수최대,2.0,
			""";

	static FeeTable table() {
		return new FeeTable(Map.of("기본요금.csv", BASE, "거리요금.csv", DISTANCE, "날짜할증.csv", DATE, "견적규칙.csv", RULES), null);
	}

	@Test
	void baseFeeByTonAndPack() {
		FeeTable t = table();
		assertThat(t.ready()).isTrue();
		assertThat(t.base(new BigDecimal("1.0"), "01")).isEqualTo(new FeeTable.Range(120000, 150000));
		// 표보다 작은 톤은 가장 작은 톤 값
		assertThat(t.base(new BigDecimal("0.5"), "01")).isEqualTo(new FeeTable.Range(120000, 150000));
		// 1톤 ~ 2.5톤 사이 비례: 2톤 = 12만 + 8만 × 2/3
		assertThat(t.base(new BigDecimal("2"), "01")).isEqualTo(new FeeTable.Range(173333, 216667));
		// 표보다 큰 톤은 가장 큰 톤 값 × 톤 비율: 7톤 = 5톤 × 1.4
		assertThat(t.base(new BigDecimal("7"), "01")).isEqualTo(new FeeTable.Range(490000, 560000));
		// 보관이사 = 포장 × 1.5 ~ 2
		assertThat(t.base(new BigDecimal("1.0"), "03")).isEqualTo(new FeeTable.Range(750000, 1200000));
		// 표에 없는 포장 방식
		assertThat(t.base(new BigDecimal("1.0"), "02")).isNull();
	}

	@Test
	void distanceBands() {
		FeeTable t = table();
		BigDecimal one = new BigDecimal("1.0");
		assertThat(t.distance(one, null)).isZero();
		assertThat(t.distance(one, 30.0)).isZero();
		assertThat(t.distance(one, 50.0)).isEqualTo(150000);
		assertThat(t.distance(one, 120.0)).isEqualTo(300000);
		// 200km 초과분은 km당 단가
		assertThat(t.distance(one, 250.0)).isEqualTo(450000 + 50 * 3000);
		assertThat(t.distance(new BigDecimal("5"), 120.0)).isEqualTo(600000);
		// 1 ~ 5톤 사이 비례: 3톤 = 30만 + 30만 × 0.5
		assertThat(t.distance(new BigDecimal("3"), 120.0)).isEqualTo(450000);
		assertThat(t.distance(new BigDecimal("7"), 120.0)).isEqualTo(840000);
	}

	@Test
	void surchargeIsLargestApplicable() {
		FeeTable t = table();
		assertThat(t.surcharge(null).percent()).isZero();
		boolean sawBoth = false;
		for (LocalDate d = LocalDate.of(2027, 1, 1); d.getYear() == 2027; d = d.plusDays(1)) {
			boolean noMove = LunarDay.isNoMoveDay(d);
			boolean weekend = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
			boolean monthEnd = d.getDayOfMonth() > d.lengthOfMonth() - 3;
			int expected = noMove && weekend ? 30 : noMove ? 20 : weekend || monthEnd ? 10 : 0;
			assertThat(t.surcharge(d).percent()).as(d.toString()).isEqualTo(expected);
			sawBoth |= expected == 30;
		}
		assertThat(sawBoth).isTrue();
	}

	@Test
	void missingFilesFallBack() {
		FeeTable none = new FeeTable("", null);
		assertThat(none.ready()).isFalse();
		assertThat(none.error()).contains("fee-dir");
		assertThat(new FeeTable("C:/없는/폴더", null).ready()).isFalse();
	}

	@Test
	void straightDistance() {
		// 서울시청 ↔ 부산시청 직선 약 325km
		double km = MoveDistance.straightKm(37.5663, 126.9779, 35.1796, 129.0756);
		assertThat(km).isBetween(320.0, 330.0);
	}
}
