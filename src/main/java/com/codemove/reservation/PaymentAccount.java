package com.codemove.reservation;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 계약금 입금 계좌 (계좌이체로 받고, 관리자가 입금을 확인한 뒤 [결제 완료]로 바꾼다).
 * 값은 application-local.yml 의 codemove.payment.* (업체 계좌라도 예금주 실명이 들어가 공개 저장소에는 두지 않음).
 * 비어 있으면 안내창은 "입금 계좌는 채팅으로 안내" 문구만 보인다.
 */
@Component
public class PaymentAccount {

	private final String bank;
	private final String account;
	private final String holder;

	public PaymentAccount(@Value("${codemove.payment.bank:}") String bank, @Value("${codemove.payment.account:}") String account,
			@Value("${codemove.payment.holder:}") String holder) {
		this.bank = bank.trim();
		this.account = account.trim();
		this.holder = holder.trim();
	}

	public boolean available() {
		return !bank.isEmpty() && !account.isEmpty();
	}

	/**
	 * 화면에 보낼 입금 안내: bank · account · holder · amount(계약금) · depositor(입금자명 = 예약자 이름).
	 * 계좌가 없으면 amount · depositor 만
	 */
	public Map<String, Object> guide(String amount, String depositor) {
		Map<String, Object> m = new LinkedHashMap<>();
		if (available()) {
			m.put("bank", bank);
			m.put("account", account);
			m.put("holder", holder);
		}
		m.put("amount", amount);
		m.put("depositor", depositor == null ? "" : depositor);
		return m;
	}
}
