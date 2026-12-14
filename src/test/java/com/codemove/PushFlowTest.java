package com.codemove;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.codemove.admin.LoginAdmin;
import com.codemove.member.LoginMember;
import com.codemove.member.MemberService;
import com.codemove.notification.PushSubscriptionMapper;
import com.codemove.web.admin.AdminAuthController;
import com.codemove.web.user.HomeController;

/** 휴대폰 알림 켜기 · 끄기 (웹 푸시 구독). 팀 DB 사용, 테스트마다 롤백. 키는 RFC 8291 예시 값이고 실제 전송은 하지 않음 */
@SpringBootTest(properties = { "codemove.notification.reminder-cron=-", "codemove.notification.flush-cron=-",
		"codemove.notification.push.public-key=BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8",
		"codemove.notification.push.private-key=yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw" })
@AutoConfigureMockMvc
@Transactional
class PushFlowTest {

	private static final String KEY = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
	private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PushSubscriptionMapper mapper;

	@Autowired
	private MemberService memberService;

	private final String endpoint = "https://fcm.googleapis.com/fcm/send/test-" + ThreadLocalRandom.current().nextLong();
	private Long first;
	private Long second;

	@BeforeEach
	void setUp() {
		first = newMember();
		second = newMember();
	}

	private Long newMember() {
		Long id = jdbc.queryForObject("SELECT SEQ_MEMBER.NEXTVAL FROM DUAL", Long.class);
		jdbc.update("INSERT INTO TBL_MEMBER (MEMBER_ID, MEMBER_NAME, PHONE, IS_VERIFIED, TERMS_AGREED_AT) VALUES (?, '푸시테스트', ?, 'Y', SYSDATE)",
				id, String.format("010-4%03d-%04d", ThreadLocalRandom.current().nextInt(1000), ThreadLocalRandom.current().nextInt(10000)));
		return id;
	}

	private static MockHttpSession member(Long id) {
		MockHttpSession s = new MockHttpSession();
		s.setAttribute(HomeController.LOGIN_KEY, new LoginMember(id, "푸시테스트", "010-0000-0000"));
		return s;
	}

	private void on(String role, String url, MockHttpSession session, int expected) throws Exception {
		mvc.perform(post("/push/on").session(session).param("role", role).param("endpoint", url).param("p256dh", KEY).param("auth", AUTH))
				.andExpect(status().is(expected));
	}

	@Test
	void memberTurnsOnAndOff() throws Exception {
		on("member", endpoint, member(first), 200);
		on("member", endpoint, member(first), 200);
		assertThat(mapper.selectByMember(first)).hasSize(1);

		// 같은 기기에 다른 회원이 로그인하면 그 회원 것으로
		on("member", endpoint, member(second), 200);
		assertThat(mapper.selectByMember(first)).isEmpty();
		assertThat(mapper.selectByMember(second)).hasSize(1);

		mvc.perform(post("/push/off").session(member(second)).param("role", "member").param("endpoint", endpoint)).andExpect(status().isOk());
		assertThat(mapper.selectByMember(second)).isEmpty();

		// 푸시 서버가 아닌 주소 · 로그인 없음 · 회원이 관리자 역할로
		on("member", "https://example.com/push", member(first), 400);
		on("member", endpoint, new MockHttpSession(), 401);
		on("admin", endpoint, member(first), 401);

		// 탈퇴하면 켜 둔 기기도 삭제
		on("member", endpoint, member(first), 200);
		memberService.withdraw(first);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM TBL_PUSH_SUBSCRIPTION WHERE MEMBER_ID = ?", Integer.class, first)).isZero();
	}

	@Test
	void onlyAdminsWithPushEnabledReceive() throws Exception {
		Long adminId = jdbc.queryForObject("SELECT SEQ_ADMIN.NEXTVAL FROM DUAL", Long.class);
		jdbc.update("INSERT INTO TBL_ADMIN (ADMIN_ID, LOGIN_ID, PASSWORD, ADMIN_NAME, PHONE) VALUES (?, ?, 'x', '푸시관리자', ?)", adminId,
				"p" + adminId, String.format("010-5%03d-%04d", ThreadLocalRandom.current().nextInt(1000), ThreadLocalRandom.current().nextInt(10000)));
		MockHttpSession admin = new MockHttpSession();
		admin.setAttribute(AdminAuthController.ADMIN_KEY, new LoginAdmin(adminId, "p" + adminId, "푸시관리자", "02"));
		admin.setAttribute(AdminAuthController.PW_CHANGED_KEY, true);

		on("admin", endpoint, admin, 200);
		assertThat(mapper.selectForAdmins()).anyMatch(s -> s.endpoint().equals(endpoint));
		mvc.perform(post("/admin/notifications/push").session(admin).param("enabled", "false")).andExpect(status().isOk());
		assertThat(mapper.selectForAdmins()).noneMatch(s -> s.endpoint().equals(endpoint));
	}

	@Test
	void screensLoadPushScript() throws Exception {
		mvc.perform(get("/push/key")).andExpect(status().isOk()).andExpect(content().string(containsString("BP4z9KsN6")));
		mvc.perform(get("/notifications").session(member(first))).andExpect(status().isOk())
				.andExpect(content().string(containsString("id=\"pushSwitch\""))).andExpect(content().string(containsString("/js/push.js")));
	}
}
