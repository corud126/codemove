package com.codemove.notification;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 웹 푸시 구독. receiverType 은 TBL_NOTIFICATION 과 같음 (01 회원 · 02 관리자) */
@Mapper
public interface PushSubscriptionMapper {

	int insert(@Param("receiverType") String receiverType, @Param("ownerId") Long ownerId, @Param("s") PushSubscription subscription);

	int delete(@Param("receiverType") String receiverType, @Param("endpoint") String endpoint);

	/** 사라진 구독 정리 (받는 쪽과 상관없이) */
	int deleteEndpoint(String endpoint);

	int deleteByMember(Long memberId);

	/** 활성 회원이 켠 기기 */
	List<PushSubscription> selectByMember(Long memberId);

	/** 알림 받기(PUSH_ENABLED = 'Y')인 활성 관리자가 켠 기기 */
	List<PushSubscription> selectForAdmins();
}
