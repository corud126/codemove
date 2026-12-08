package com.codemove.common.address;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 출발 · 도착 주소 사이 예상 도로 거리(km) = 카카오 좌표 직선거리 × 도로 계수(기본 1.3).
 * 길찾기 API 없이 예상 금액의 거리 구간(50km 단위)만 고르는 용도. 좌표를 못 찾거나 꺼져 있으면(distance-enabled=false) null.
 */
@Component
public class MoveDistance {

	private static final double EARTH_KM = 6371.0;
	private static final int CACHE_LIMIT = 500;

	private final AddressSearch search;
	private final double roadFactor;
	private final boolean enabled;
	private final Map<String, double[]> cache = new ConcurrentHashMap<>();

	public MoveDistance(AddressSearch search, @Value("${codemove.quote.road-factor:1.3}") double roadFactor,
			@Value("${codemove.quote.distance-enabled:true}") boolean enabled) {
		this.enabled = enabled;
		this.search = search;
		this.roadFactor = roadFactor;
	}

	public Double km(String fromRoad, String toRoad) {
		if (!enabled) {
			return null;
		}
		double[] a = point(fromRoad);
		double[] b = point(toRoad);
		if (a == null || b == null) {
			return null;
		}
		return straightKm(a[0], a[1], b[0], b[1]) * roadFactor;
	}

	/** 위도 · 경도 두 점 사이 직선거리(km, 하버사인) */
	public static double straightKm(double lat1, double lng1, double lat2, double lng2) {
		double dLat = Math.toRadians(lat2 - lat1);
		double dLng = Math.toRadians(lng2 - lng1);
		double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
				+ Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
		return 2 * EARTH_KM * Math.asin(Math.sqrt(h));
	}

	/** [위도, 경도] */
	private double[] point(String road) {
		if (road == null || road.isBlank()) {
			return null;
		}
		String key = road.trim();
		double[] hit = cache.get(key);
		if (hit != null) {
			return hit;
		}
		AddressSearch.Address found = search.search(key).stream().filter(x -> x.lat() != null && x.lng() != null).findFirst()
				.orElse(null);
		if (found == null) {
			return null;
		}
		double[] p = { found.lat(), found.lng() };
		if (cache.size() < CACHE_LIMIT) {
			cache.put(key, p);
		}
		return p;
	}
}
