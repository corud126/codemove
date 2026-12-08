package com.codemove;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.codemove.member.LoginMember;
import com.codemove.request.PriceCalculator;
import com.codemove.web.user.HomeController;

/** 이사 견적 요청: 영상 → 분석 → 예상 금액 → 제출(요청 + 견적서 초안). 팀 DB 사용, 테스트마다 롤백 */
// 주소 검색은 외부(카카오) 호출 없이 예시 주소로: 로컬 설정의 카카오 키를 비운다
@SpringBootTest(properties = { "codemove.quote.upload-dir=build/test-uploads", "codemove.kakao.rest-api-key=",
		"codemove.oauth.providers.kakao.client-id=" })
@AutoConfigureMockMvc
@Transactional
class QuoteFlowTest {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PriceCalculator priceCalculator;

	private MockHttpSession session;
	private Long memberId;
	private String phone;

	/** 로그인한 회원 (테스트 안에서 만들고 롤백) */
	@BeforeEach
	void login() {
		phone = String.format("010-8%03d-%04d", ThreadLocalRandom.current().nextInt(1000), ThreadLocalRandom.current().nextInt(10000));
		memberId = jdbc.queryForObject("SELECT SEQ_MEMBER.NEXTVAL FROM DUAL", Long.class);
		jdbc.update("INSERT INTO TBL_MEMBER (MEMBER_ID, MEMBER_NAME, PHONE, IS_VERIFIED, TERMS_AGREED_AT) VALUES (?, '견적테스트', ?, 'Y', SYSDATE)",
				memberId, phone);
		session = new MockHttpSession();
		session.setAttribute(HomeController.LOGIN_KEY, new LoginMember(memberId, "견적테스트", phone));
	}

	private static String form(String date) {
		String dateJson = date == null ? "null" : "\"" + date + "\"";
		return """
				{"items":[
				  {"name":"냉장고","size":"중형","count":1,"aiIndex":0,"review":false},
				  {"name":"소파","size":"중형","count":1,"aiIndex":2,"review":true},
				  {"name":"이사박스","size":"중형","count":13,"aiIndex":3,"review":false},
				  {"name":"피아노","size":"대형","count":1,"aiIndex":null,"review":false}],
				 "house":"원룸","pack":"일반포장",
				 "from":{"road":"서울 강남구 테헤란로 123","detail":"301호"},
				 "to":{"road":"서울 서초구 서초대로 456","detail":""},
				 "date":%s,"time":"오전"}
				""".formatted(dateJson);
	}

	private void uploadAndAnalyze() throws Exception {
		mvc.perform(multipart("/quote/video").file(new MockMultipartFile("video", "우리집.mp4", "video/mp4", new byte[] { 1, 2, 3 }))
				.session(session))
				.andExpect(status().isOk()).andExpect(jsonPath("$.fileName").value("우리집.mp4"));
		mvc.perform(post("/quote/analyze").session(session))
				.andExpect(status().isOk()).andExpect(jsonPath("$.state").value("DONE")) // 테스트는 Gemini 키가 없어 더미로 바로 끝남
				.andExpect(jsonPath("$.items[0].name").value("냉장고"))
				.andExpect(jsonPath("$.items[0].size").value("중형"))
				.andExpect(jsonPath("$.items[2].review").value(true));
	}

	@Test
	void tonRule() {
		// 적재 부피 = 물품 부피 × 2.0 → 5톤(35) 채우고 남은 짐은 "1톤 2대"와 "들어가는 가장 작은 차" 중 톤 합이 작은 쪽
		assertThat(priceCalculator.ton(new BigDecimal("4.0"))).isEqualByComparingTo("1"); // 8 → 1톤
		assertThat(priceCalculator.ton(new BigDecimal("7.7"))).isEqualByComparingTo("2"); // 15.4 → 1톤 2대 < 2.5톤
		assertThat(priceCalculator.ton(new BigDecimal("12.8"))).isEqualByComparingTo("5"); // 25.6 > 3.5톤(25) → 5톤
		assertThat(priceCalculator.ton(new BigDecimal("30.0"))).isEqualByComparingTo("8.5"); // 60 → 5톤 + 3.5톤
	}

	@Test
	void submitCreatesRequestAndDraftQuote() throws Exception {
		uploadAndAnalyze();
		String date = LocalDate.now().plusDays(10).toString();

		mvc.perform(post("/quote/estimate").session(session).contentType(MediaType.APPLICATION_JSON).content(form(date)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.count").value(16))
				// 6.43 × 2.0 = 12.86 → 1톤 2대(2톤) · 일반 2톤 기본요금 17~22만 (요금표, 할증 · 거리 전)
				.andExpect(jsonPath("$.ton").value(2)).andExpect(jsonPath("$.trucks").value("1톤 × 2"))
				.andExpect(jsonPath("$.min").value(org.hamcrest.Matchers.greaterThanOrEqualTo(170000)))
				.andExpect(jsonPath("$.km").doesNotExist());

		mvc.perform(post("/quote").session(session).contentType(MediaType.APPLICATION_JSON).content(form(date)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.redirect").value("/quote/complete"));
		assertThat(session.getAttribute("quoteSession")).isNull();

		Map<String, Object> req = jdbc.queryForMap("SELECT * FROM TBL_MOVE_REQUEST WHERE MEMBER_ID = ?", memberId);
		assertThat(req.get("HOUSE_TYPE")).isEqualTo("01");
		assertThat(req.get("PACK_TYPE")).isEqualTo("01");
		assertThat(req.get("PREFER_TIME")).isEqualTo("01");
		assertThat(req.get("FROM_DETAIL")).isEqualTo("301호");
		assertThat(req.get("TO_DETAIL")).isNull();
		// 품목기준표(로컬 CSV) 품목 · 크기별 CBM: 냉장고 중 0.68 + 소파 중 1.80 + 이사박스 중 0.077×13 = 1.00 + 피아노 대 2.95 = 6.43
		assertThat((BigDecimal) req.get("AI_CBM")).isEqualByComparingTo("6.43");
		// AI 품목 3개 신뢰도 평균 (사용자 추가 품목 제외)
		assertThat(((BigDecimal) req.get("AI_CONFIDENCE")).intValue()).isEqualTo((96 + 62 + 91) / 3);
		Long requestId = ((BigDecimal) req.get("REQUEST_ID")).longValue();

		assertThat(jdbc.queryForList("SELECT ITEM_NAME || ':' || SOURCE || ':' || NEEDS_REVIEW FROM TBL_REQUEST_ITEM WHERE REQUEST_ID = ? ORDER BY RE_ITEM_ID",
				String.class, requestId)).containsExactly("냉장고:01:N", "소파:01:Y", "이사박스:01:N", "피아노:02:N");
		assertThat(jdbc.queryForObject("SELECT FILE_NAME FROM TBL_RE_VIDEO WHERE REQUEST_ID = ?", String.class, requestId))
				.isEqualTo("우리집.mp4");

		Map<String, Object> quote = jdbc.queryForMap("SELECT * FROM TBL_QUOTE WHERE REQUEST_ID = ?", requestId);
		assertThat(quote.get("STATUS")).isEqualTo("01");
		assertThat(quote.get("SOURCE_TYPE")).isEqualTo("01");
		assertThat((String) quote.get("QUOTE_NO")).matches("QT-\\d{8}-\\d{4}");
		assertThat(quote.get("CONTACT_NAME")).isEqualTo("견적테스트");
		assertThat(quote.get("CONTACT_PHONE")).isEqualTo(phone);
		assertThat(quote.get("FROM_ADDRESS")).isEqualTo("서울 강남구 테헤란로 123, 301호");
		assertThat((BigDecimal) quote.get("VOLUME_TON")).isEqualByComparingTo("2.0");
		long moving = ((BigDecimal) quote.get("MOVING_COST")).longValue();
		assertThat(moving).isEqualTo(((BigDecimal) req.get("AI_EST_AMOUNT")).longValue());
		assertThat(((BigDecimal) quote.get("DEPOSIT_AMOUNT")).longValue()).isEqualTo(moving / 10);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM TBL_QUOTE_ITEM WHERE QUOTE_ID = ?", Integer.class, quote.get("QUOTE_ID")))
				.isEqualTo(4);
	}

	@Test
	void undecidedDateShowsRangeButCannotRequest() throws Exception {
		uploadAndAnalyze();
		// 날짜 없이 예상 금액(범위)은 볼 수 있다
		mvc.perform(post("/quote/estimate").session(session).contentType(MediaType.APPLICATION_JSON).content(form(null)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.min").isNumber()).andExpect(jsonPath("$.max").isNumber());
		// 견적 요청은 날짜가 있어야 한다 (12-02: 날짜 미정 요청은 승인할 수 없어 관리자가 따로 연락해야 했음)
		mvc.perform(post("/quote").session(session).contentType(MediaType.APPLICATION_JSON).content(form(null)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("견적을 요청하려면 이사 날짜를 골라 주세요."));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM TBL_MOVE_REQUEST WHERE MEMBER_ID = ?", Integer.class, memberId)).isZero();
		// 확정 마감(기본: 이사 전날) 안쪽 날짜(오늘)도 요청할 수 없다
		mvc.perform(post("/quote").session(session).contentType(MediaType.APPLICATION_JSON)
				.content(form(LocalDate.now().toString()))).andExpect(status().isBadRequest());
	}

	@Test
	void rejectsInvalidInput() throws Exception {
		// 영상 없이 제출
		mvc.perform(post("/quote").session(session).contentType(MediaType.APPLICATION_JSON).content(form(null)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("영상을 먼저 올려 주세요."));
		// 동영상이 아닌 파일
		mvc.perform(multipart("/quote/video").file(new MockMultipartFile("video", "a.txt", "text/plain", new byte[] { 1 }))
				.session(session)).andExpect(status().isBadRequest());
		// 분석이 받지 않는 동영상 형식 (mp4 · mov · webm 만)
		mvc.perform(multipart("/quote/video").file(new MockMultipartFile("video", "a.avi", "video/x-msvideo", new byte[] { 1 }))
				.session(session)).andExpect(status().isBadRequest());
		// 분석 시작 전 상태 조회
		mvc.perform(get("/quote/analyze/status").session(session)).andExpect(status().isBadRequest());
		uploadAndAnalyze();
		// 지난 날짜
		mvc.perform(post("/quote").session(session).contentType(MediaType.APPLICATION_JSON)
				.content(form(LocalDate.now().minusDays(1).toString())))
				.andExpect(status().isBadRequest());
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM TBL_MOVE_REQUEST WHERE MEMBER_ID = ?", Integer.class, memberId)).isZero();
	}

	@Test
	void addressAndCalendar() throws Exception {
		mvc.perform(get("/quote/address").session(session).param("q", "테헤란로"))
				.andExpect(status().isOk()).andExpect(jsonPath("$[0].road").value("서울 강남구 테헤란로 123"));
		mvc.perform(get("/quote/calendar").session(session).param("month", "2026-12"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.closed").isArray());
		mvc.perform(get("/quote").session(session)).andExpect(status().isOk());
	}
}
