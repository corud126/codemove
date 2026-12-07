package com.codemove.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.codemove.chat.ChatbotEngine.Button;
import com.codemove.chat.ChatbotEngine.Question;
import com.codemove.chat.ChatbotEngine.Reply;

/** 챗봇 3단계: 등록 답변 → AI → 상담사 연결 (DB · 외부 API 없이) */
class HybridChatbotEngineTest {

	private ScenarioChatbotEngine scenario;
	private ChatbotAiClient ai;
	private HybridChatbotEngine engine;
	private final Reply fallback = new Reply("문의 내용을 확인했어요.", null, List.of(new Button("상담사 연결", "agent", null)));

	@BeforeEach
	void setUp() {
		scenario = mock(ScenarioChatbotEngine.class);
		ai = mock(ChatbotAiClient.class);
		when(scenario.fallback()).thenReturn(fallback);
		when(scenario.knowledge(any())).thenReturn("■ 운영 시간\n평일 9시~18시\n");
		when(scenario.memberContext(any())).thenReturn("예약: 없음");
		engine = new HybridChatbotEngine(scenario, ai);
	}

	private static Question q(String text) {
		return new Question(1L, "고객", text, null);
	}

	@Test
	void registeredAnswerComesFirstWithoutAi() {
		when(scenario.match(any())).thenReturn(new Reply("평일 9시~18시에 상담해요.", 10L, List.of()));
		Reply r = engine.answer(q("운영 시간이 어떻게 돼요?"));
		assertThat(r.text()).isEqualTo("평일 9시~18시에 상담해요.");
		assertThat(r.buttons()).isEmpty();
		verify(ai, never()).ask(anyString());
	}

	@Test
	void aiAnswersWhenNothingRegistered() {
		when(scenario.match(any())).thenReturn(null);
		when(ai.ask(anyString())).thenReturn(new ChatbotAiClient.AiAnswer("일반적으로 이사 2주 전에 인터넷 이전을 신청해요.", true, false));
		Reply r = engine.answer(q("인터넷 이전은 언제 신청해요?"));
		assertThat(r.text()).startsWith("일반적으로");
		assertThat(r.buttons()).isEmpty();
	}

	@Test
	void noGroundsFallsBackToMenuAndAgent() {
		when(scenario.match(any())).thenReturn(null);
		when(ai.ask(anyString())).thenReturn(new ChatbotAiClient.AiAnswer("잘 모르겠어요.", false, false));
		assertThat(engine.answer(q("주차 요금 얼마예요?"))).isSameAs(fallback);
		// AI 실패(키 없음 · 크레딧 소진)도 같은 기본 안내
		when(ai.ask(anyString())).thenReturn(null);
		assertThat(engine.answer(q("주차 요금 얼마예요?"))).isSameAs(fallback);
	}

	@Test
	void sensitiveQuestionsPutAgentFirst() {
		when(scenario.match(any())).thenReturn(new Reply("예약 취소는 내 이사 > 예약 상세에서 할 수 있어요.", 11L,
				List.of(new Button("내 이사", "link", "/move"))));
		Reply r = engine.answer(q("이사 취소하면 계약금 환불돼요?"));
		assertThat(r.buttons()).extracting(Button::type).containsExactly("agent", "link");
		assertThat(r.text()).contains("상담사");
		// AI 가 상담이 필요하다고 판단한 경우도
		when(scenario.match(any())).thenReturn(null);
		when(ai.ask(anyString())).thenReturn(new ChatbotAiClient.AiAnswer("상담사가 확인해 안내해 드릴게요.", false, true));
		assertThat(engine.answer(q("짐이 생각보다 많아졌어요")).buttons()).extracting(Button::type).containsExactly("agent");
	}

	@Test
	void askingForHumanGoesStraightToAgent() {
		Reply r = engine.answer(q("상담원이랑 얘기하고 싶어요"));
		assertThat(r.buttons()).extracting(Button::type).containsExactly("agent");
		verify(scenario, never()).match(any());
		verify(ai, never()).ask(anyString());
	}

	@Test
	void topicButtonsUseRegisteredAnswer() {
		Reply topic = new Reply("견적 안내", 3L, List.of());
		when(scenario.answer(any())).thenReturn(topic);
		assertThat(engine.answer(new Question(1L, "고객", "견적", 3L))).isSameAs(topic);
	}

	@Test
	void promptHasKnowledgeMemberAndQuestionOnly() {
		String p = engine.prompt(q("손 없는 날이 뭐예요?"));
		assertThat(p).contains("평일 9시~18시").contains("예약: 없음").contains("손 없는 날이 뭐예요?").doesNotContain("{{");
		assertThat(p).contains("이사 일반 상식");
	}

	@Test
	void aiJsonParsing() {
		assertThat(ChatbotAiClient.parse("{\"answer\":\"네\",\"answerable\":true,\"escalate\":false}").answerable()).isTrue();
		assertThat(ChatbotAiClient.parse("{\"answer\":\"\",\"answerable\":true}")).isNull();
		assertThat(ChatbotAiClient.parse("깨짐")).isNull();
	}
}
