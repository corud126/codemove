package com.codemove.request;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import com.codemove.videoanalysis.ItemStandardCatalog;
import com.codemove.videoanalysis.TruckLoadService;

/**
 * 예상 금액 · 짐 톤수 (요금표 기타/요금표 읽어주세요.md 계산 순서).
 * 톤 = 물품 부피 × 적재계수(2.0) → 트럭 조합 톤 합 (TruckLoadService)
 * 예상 금액 = 기본요금(톤 × 포장 방식) × (1 + 날짜 할증) + 거리 추가 금액, 최소~최대 · 만 원 단위.
 * 사다리차 · 옵션 · 보관료는 넣지 않는다 (관리자가 견적서에서 더함).
 * 요금표나 트럭 기준이 없으면 예전 임시 규칙(codemove.quote.pricing · cbm-per-ton)으로 계산한다.
 */
@Component
@EnableConfigurationProperties(QuoteProperties.class)
public class PriceCalculator {

	/** PACK_TYPE 02 반포장 */
	private static final String PARTIAL_PACK = "02";

	private final QuoteProperties props;
	private final FeeTable fees;
	private final TruckLoadService truckLoad;
	private final ItemStandardCatalog standards;

	public PriceCalculator(QuoteProperties props, FeeTable fees, TruckLoadService truckLoad, ItemStandardCatalog standards) {
		this.props = props;
		this.fees = fees;
		this.truckLoad = truckLoad;
		this.standards = standards;
	}

	/**
	 * amount: 최소 · 최대 중간 · ton: 짐 톤 · trucks: "5톤 + 1톤 × 2"(트럭 기준이 없으면 null) · km: 예상 도로 거리(모르면 null)
	 * surcharge: 붙은 날짜 할증 이름(없으면 null) · surchargePercent: 그 비율
	 */
	public record Estimate(long amount, long min, long max, BigDecimal ton, String trucks, Integer km, String surcharge,
			int surchargePercent) {
	}

	/** 짐 톤: 트럭 기준이 있으면 트럭 조합 톤 합, 없으면 CBM ÷ cbmPerTon 을 tonStep 단위 올림 */
	public BigDecimal ton(BigDecimal cbm) {
		TruckLoadService.Load load = load(cbm);
		return load != null ? load.ton() : legacyTon(cbm);
	}

	private TruckLoadService.Load load(BigDecimal cbm) {
		List<ItemStandardCatalog.Truck> trucks = standards.snapshot().trucks();
		return trucks.isEmpty() ? null : truckLoad.estimate(cbm, trucks);
	}

	private BigDecimal legacyTon(BigDecimal cbm) {
		BigDecimal steps = cbm.divide(props.cbmPerTon(), 6, RoundingMode.HALF_UP)
				.divide(props.tonStep(), 0, RoundingMode.CEILING);
		return steps.multiply(props.tonStep()).max(props.minTon()).setScale(1, RoundingMode.HALF_UP);
	}

	/** 날짜 · 거리 모름 */
	public Estimate estimate(BigDecimal cbm, String packType) {
		return estimate(cbm, packType, null, null);
	}

	public Estimate estimate(BigDecimal cbm, String packType, LocalDate date, Double km) {
		TruckLoadService.Load load = load(cbm);
		BigDecimal ton = load != null ? load.ton() : legacyTon(cbm);
		String trucks = load != null ? load.label() : null;
		FeeTable.Range base = fees.ready() ? fees.base(ton, packType) : null;
		if (base == null) {
			return legacy(cbm, packType, ton, trucks);
		}
		FeeTable.Surcharge s = fees.surcharge(date);
		long distance = fees.distance(ton, km);
		long min = round(BigDecimal.valueOf(base.min()).multiply(rate(s)).add(BigDecimal.valueOf(distance)));
		long max = round(BigDecimal.valueOf(base.max()).multiply(rate(s)).add(BigDecimal.valueOf(distance)));
		return new Estimate(roundUnit((min + max) / 2), min, max, ton, trucks, km == null ? null : (int) Math.round(km),
				s.name(), s.percent());
	}

	private static BigDecimal rate(FeeTable.Surcharge s) {
		return BigDecimal.valueOf(100 + s.percent()).movePointLeft(2);
	}

	/** 예전 임시 규칙: (기본 요금 + 톤당 요금 × 톤) × 포장 방식 배율, 범위 배율 */
	private Estimate legacy(BigDecimal cbm, String packType, BigDecimal ton, String trucks) {
		QuoteProperties.Pricing p = props.pricing();
		BigDecimal base = BigDecimal.valueOf(p.baseFee()).add(BigDecimal.valueOf(p.perTon()).multiply(legacyTon(cbm)));
		if (PARTIAL_PACK.equals(packType)) {
			base = base.multiply(p.partialPackRate());
		}
		return new Estimate(round(base), round(base.multiply(p.rangeMinRate())), round(base.multiply(p.rangeMaxRate())), ton,
				trucks, null, null, 0);
	}

	/** 견적서 초안의 이사비용: 범위 중간 (날짜를 알아도 기본요금이 최소~최대라 같음) */
	public long movingCost(Estimate estimate, boolean dateKnown) {
		return dateKnown ? estimate.amount() : roundUnit((estimate.min() + estimate.max()) / 2);
	}

	public long deposit(long total) {
		return BigDecimal.valueOf(total).multiply(props.depositRate()).setScale(0, RoundingMode.HALF_UP).longValue();
	}

	private long round(BigDecimal value) {
		long unit = props.pricing().roundUnit();
		return value.divide(BigDecimal.valueOf(unit), 0, RoundingMode.HALF_UP).longValue() * unit;
	}

	private long roundUnit(long value) {
		return round(BigDecimal.valueOf(value));
	}
}
