package com.codemove.quote;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.codemove.domain.Quote;

/**
 * AI 가 읽은 견적서 값이 확인 · 수정 화면의 저장 검증(QuoteService.applySheet)을 그대로 통과하는지.
 * 키가 없는 테스트 환경에서도 GeminiSheetReader 가 쓰이고(키 없으면 null → 직접 입력), 변환 결과는 저장 형식에 맞아야 한다.
 */
@SpringBootTest
class GeminiSheetReaderFlowTest {

	@Autowired
	private QuoteService quoteService;

	@Autowired
	private SheetReader sheetReader;

	@Test
	void readFormPassesSaveValidation() {
		assertThat(sheetReader).isInstanceOf(GeminiSheetReader.class);
		SheetForm r = GeminiSheetReader.toForm(GeminiSheetReaderTest.SAMPLE);
		// 견적일이 빈 종이 견적서가 많다 → 읽은 뒤 '확인이 필요한 항목' 화면으로 가서 관리자가 채운다
		assertThat(QuoteRegisterService.nextAfterRead(new RegisterDraft("photo", "x.jpg", "x.jpg", true, r, null, false)))
				.isEqualTo("unrecognized");
		// 업체명은 읽기 단계(QuoteRegisterService.read)가 비어 있으면 기본값으로, 견적일은 관리자가 입력한 값
		SheetForm f = new SheetForm("명품익스프레스", r.customer(), r.phone(), "26.09.01", r.origin(), r.moveDate(), r.destination(),
				r.transportDate(), r.items(), r.options(), r.workMethod(), r.transports(), r.volume(), r.note(), r.movingCost(),
				r.fromLadderFloor(), r.departureLadder(), r.toLadderFloor(), r.destinationLadder());
		Quote q = new Quote();
		QuoteService.Parsed parsed = quoteService.applySheet(q, f);
		// 버린 식탁을 뺀 6개 품목, 벽걸이TV · LG워시타워 옵션, 포장 · 6톤 · 이사비용 220만원
		assertThat(parsed.items()).hasSize(6);
		assertThat(parsed.options()).hasSize(2); // 벽걸이TV · LG워시타워(10)
		assertThat(q.getVolumeTon()).isEqualByComparingTo("6");
		assertThat(q.getMovingCost()).isEqualTo(2_200_000L);
	}
}
