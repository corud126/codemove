package com.codemove.chat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 챗봇 3단계 (발표 계획: 자주 묻는 질문은 내부 답변 → 그 밖은 외부 AI → 어려운 문의는 상담원).
 * 1. 내부 답변: 관리자가 등록한 주제 · 로어북 · 예약/견적 조회 (ScenarioChatbotEngine, 키 없이 동작)
 * 2. 외부 AI: 1에서 못 찾은 질문만. 업체 고유 내용은 등록 자료 · 고객 현황만 근거, 이사 일반 상식은 답해도 됨 (chat/chatbot-prompt.txt)
 * 3. 상담원: 민감한 문의(파손 · 환불 · 취소 · 가격 조정 · 불만 · 일정 변경)나 사람을 찾으면 답과 함께 [상담사 연결]을 맨 앞에.
 *    AI 가 근거가 없거나 실패하면 기본 안내(퀵메뉴 + 상담사 연결)
 * AI 는 24시간 답한다. 상담 시간 밖의 상담사 연결은 ChatService 가 부재 안내로 처리한다.
 */
@Slf4j
@Primary
@Component
public class HybridChatbotEngine implements ChatbotEngine {

	static final String AGENT = "상담사 연결";
	/** 사람을 찾는 말 → 바로 연결 안내 */
	static final Pattern HUMAN = Pattern.compile(".*(상담사|상담원|사람이랑|사람과|직원|사장님|대표님|통화|전화\\s*(해|주|드|가능|번호)).*");
	/** 민감한 문의 → 답은 하되 상담사 연결을 맨 앞에 */
	static final Pattern SENSITIVE = Pattern.compile(
			".*(파손|깨졌|깨진|부서|망가|긁|흠집|분실|잃어|없어졌|보상|배상|환불|취소|위약|깎|할인|가격\\s*조정|비싸|불만|항의|화나|짜증|신고|사고|다쳤"
					// 일정 변경: "날짜를 다음 주로 바꾸고 싶어요"처럼 사이에 다른 말이 들어가도 (12-07 실험에서 놓침)
					+ "|(일정|날짜|이사일|시간).{0,12}(변경|바꾸|바꿔|옮기|옮겨|미루|미뤄|당기|당겨)).*");

	private final ScenarioChatbotEngine scenario;
	private final ChatbotAiClient ai;
	private final String template;

	public HybridChatbotEngine(ScenarioChatbotEngine scenario, ChatbotAiClient ai) {
		this.scenario = scenario;
		this.ai = ai;
		this.template = load();
	}

	@Override
	public Reply answer(Question q) {
		// 퀵메뉴 · 주제 버튼은 등록된 답 그대로
		if (q.topicId() != null) {
			return scenario.answer(q);
		}
		String text = q.text() == null ? "" : q.text();
		if (HUMAN.matcher(text).matches()) {
			return new Reply("상담사와 바로 이야기할 수 있도록 연결해 드릴게요.\n아래 [상담사 연결]을 눌러 주세요.", null,
					List.of(new Button(AGENT, "agent", null)));
		}
		boolean sensitive = SENSITIVE.matcher(text).matches();
		Reply r = scenario.match(q);
		String source = "내부";
		if (r == null) {
			ChatbotAiClient.AiAnswer a = ai.ask(prompt(q));
			if (a != null && a.answerable()) {
				r = new Reply(a.answer(), null, List.of());
				source = "AI";
				sensitive = sensitive || a.escalate();
			} else if (a != null && a.escalate()) {
				r = new Reply(a.answer(), null, List.of());
				source = "AI";
				sensitive = true;
			}
		}
		if (r == null) {
			log.info("챗봇 기본 안내 (등록 답 · AI 모두 없음)");
			return scenario.fallback();
		}
		log.info("챗봇 답변 출처 {}{}", source, sensitive ? " · 상담사 안내" : "");
		return sensitive ? withAgent(r) : r;
	}

	/** 민감한 문의: 상담사가 맡는다는 한 줄 + [상담사 연결]을 맨 앞에 */
	static Reply withAgent(Reply r) {
		List<Button> buttons = new ArrayList<>();
		buttons.add(new Button(AGENT, "agent", null));
		r.buttons().stream().filter(b -> !"agent".equals(b.type())).forEach(buttons::add);
		String note = "정확한 처리는 상담사가 확인해 안내해 드려요.";
		String text = r.text().contains("상담사") ? r.text() : r.text() + "\n" + note;
		return new Reply(text, r.topicId(), List.copyOf(buttons));
	}

	String prompt(Question q) {
		String knowledge = scenario.knowledge(q.text());
		return template.replace("{{KNOWLEDGE}}", knowledge.isBlank() ? "(등록된 안내 없음)" : knowledge)
				.replace("{{MEMBER}}", scenario.memberContext(q.memberId()))
				.replace("{{QUESTION}}", q.text() == null ? "" : q.text());
	}

	private static String load() {
		try (InputStream in = HybridChatbotEngine.class.getResourceAsStream("/chat/chatbot-prompt.txt")) {
			if (in == null) {
				throw new IllegalStateException("chat/chatbot-prompt.txt 가 없어요");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
