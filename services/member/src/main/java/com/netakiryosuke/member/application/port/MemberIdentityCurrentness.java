package com.netakiryosuke.member.application.port;

import com.netakiryosuke.member.domain.entity.MemberIdentityLink;

public interface MemberIdentityCurrentness {
    /**
     * 有効かつ確認済みならtrue、無効または未確認が確定した場合のみfalse。
     * 照合不能時は結果を返さない。
     */
    boolean isActiveAndVerified(MemberIdentityLink link);
}
