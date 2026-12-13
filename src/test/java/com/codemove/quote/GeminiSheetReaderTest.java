package com.codemove.quote;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 수기 견적서 AI 응답 → 확인 · 수정 화면 값 변환 (가상 고객 정보, 실제 견적서 형식과 표기법) */
class GeminiSheetReaderTest {

	static final String SAMPLE = """
			{"customer":"홍길동","phone":"010-0000-0000","origin":"서울 강남구 테헤란로 1","destination":"경기 성남시 분당구 2",
			 "estimate_date":"","move_date":"26.9.15","move_time":"07:30","transport_date":"26.9.15",
			 "items":[
			  {"room":"안방","name":"침대 퀸","quantity":1,"unit":"개","category":"가구","mark":"가져감"},
			  {"room":"거실","name":"TV 65인치","quantity":1,"unit":"대","category":"전자기기","mark":"가져감"},
			  {"room":"주방","name":"식탁","quantity":1,"unit":"개","category":"가구","mark":"버림"},
			  {"room":"주방","name":"냉장고 4도어","quantity":1,"unit":"대","category":"전자기기","mark":"가져감"},
			  {"room":"현관","name":"바구니(팬트리 3×7)","quantity":21,"unit":"개","category":"생활용품","mark":"가져감"},
			  {"room":"베란다","name":"기타(박스류)","quantity":5,"unit":"개","category":"기타","mark":"가져감","note":"5개 이상"},
			  {"room":"방1","name":"행거","quantity":1,"unit":"개","category":"가구","mark":"확인필요","note":"고정","needs_review":true}
			 ],
			 "options":[{"name":"벽걸이TV","choice1":true,"choice2":true,"cost":""},{"name":"LG워시타워","choice1":true,"cost":"100000"},{"name":"수납장","choice1":true,"cost":"20000"}],
			 "work_method":"포장","transports":{"ladder_from":false,"ladder_to":true,"elevator_from":true},
			 "volume_ton":"6","truck_note":"5톤 1대 1톤 1대","total_cost":"220만원","to_ladder_floor":"11층",
			 "unreadable":["견적일"],"note":"인터넷 16일 예약"}""";

	@Test
	void paperSheetBecomesDigitalForm() {
		SheetForm f = GeminiSheetReader.toForm(SAMPLE);
		assertThat(f).isNotNull();
		assertThat(f.customer()).isEqualTo("홍길동");
		// 날짜는 YY.MM.DD, 정해진 작업 시각이 아니면 날짜만 + 비고
		assertThat(f.moveDate()).isEqualTo("26.09.15");
		assertThat(f.transportDate()).isEqualTo("26.09.15");
		assertThat(f.estimateDate()).isEmpty();
		assertThat(f.note()).contains("포장 시각 07:30");
		// 방별 품목 → 분류 칸 [전자기기, 수량, 가구, 수량, 생활용품, 수량, 기타, 수량], 버린 식탁은 빠지고 비고로
		assertThat(f.items()).hasSize(2);
		assertThat(f.items().get(0)).containsExactly("TV 65인치", "1대", "침대 퀸", "1개", "바구니(팬트리 3×7)", "21개", "기타(박스류)", "5개");
		assertThat(f.items().get(1)).containsExactly("냉장고 4도어", "1대", "행거", "1개", "", "", "", "");
		assertThat(f.note()).contains("버림(X): 식탁").contains("행거(고정)").contains("기타(박스류): 5개 이상");
		// 옵션은 디지털 순서(벽걸이TV = 4번째, LG워시타워 = 10번째), 10종에 없는 것은 비고
		assertThat(f.options()).hasSize(10);
		assertThat(f.options().get(3).on1()).isTrue();
		assertThat(f.options().get(9).on1()).isTrue();
		assertThat(f.options().get(9).cost()).isEqualTo("100000");
		assertThat(f.note()).contains("옵션 수납장 20000원").doesNotContain("LG워시타워");
		// 사다리차 · 승강기 · 계단, 작업 방식, 톤, 총비용 → 이사비용, 사다리 층수
		assertThat(f.transports().get(0).to()).isTrue();
		assertThat(f.transports().get(1).from()).isTrue();
		assertThat(f.workMethod()).isEqualTo("포장");
		assertThat(f.volume()).isEqualTo("6톤");
		// 이사물량 칸에 차 대수만 적고 트럭 구성을 따로 적은 경우 → 트럭 톤 합계
		assertThat(GeminiSheetReader.truckTons("5톤 1대 1톤 1대")).isEqualTo("6");
		assertThat(GeminiSheetReader.truckTons("2.5톤 2대")).isEqualTo("5");
		assertThat(GeminiSheetReader.truckTons("없음")).isNull();
		SheetForm two = GeminiSheetReader.toForm(SAMPLE.replace("\"volume_ton\":\"6\"", "\"volume_ton\":\"2\""));
		assertThat(two.volume()).isEqualTo("6톤");
		assertThat(two.note()).contains("트럭 합계 6톤");
		assertThat(f.movingCost()).isEqualTo("2200000"); // "220만원" → 원 단위
		assertThat(GeminiSheetReader.money("1,500,000원")).isEqualTo("1500000");
		assertThat(GeminiSheetReader.money("150만")).isEqualTo("1500000");
		assertThat(f.toLadderFloor()).isEqualTo("11");
		assertThat(f.note()).contains("트럭 5톤 1대 1톤 1대").contains("읽지 못한 칸: 견적일").contains("인터넷 16일 예약");
	}

	@Test
	void unknownValuesAreBlankedNotFailed() {
		SheetForm f = GeminiSheetReader.toForm("""
				{"move_date":"9월 15일","work_method":"고급","items":[{"name":"","quantity":1,"category":"가구","mark":"가져감"}]}""");
		assertThat(f.moveDate()).isEmpty();
		assertThat(f.workMethod()).isNull();
		assertThat(f.note()).contains("작업내용 고급");
		assertThat(f.items()).isEmpty();
		assertThat(GeminiSheetReader.toForm("깨진 응답")).isNull();
		assertThat(GeminiSheetReader.date("26.6.5")).isEqualTo("26.06.05");
		assertThat(GeminiSheetReader.date("26.13.5")).isEmpty();
		assertThat(GeminiSheetReader.schema()).containsKey("properties");
		assertThat(GeminiSheetReader.OPTION_NAMES).hasSize(10).startsWith("피아노").endsWith("LG워시타워");
		assertThat(List.of(GeminiSheetReader.CATEGORIES)).isNotEmpty();
	}
}
