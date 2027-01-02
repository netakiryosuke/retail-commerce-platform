package com.netakiryosuke.mockpsp.application.port;

import com.netakiryosuke.mockpsp.domain.entity.MockVerification;
import com.netakiryosuke.mockpsp.domain.valueobject.MockVerificationToken;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentCustomerId;
import com.netakiryosuke.mockpsp.domain.valueobject.PaymentMethodId;
import com.netakiryosuke.mockpsp.domain.valueobject.VerificationId;

public interface MockVerificationTokenVerifier {
    /** 検証レコードを検索するための未信頼参照だけを取得する。 */
    VerificationId identify(MockVerificationToken token);

    /** 保存済み鍵版・ダイジェスト、商店・顧客・手段に対して暗号学的に検証する。 */
    boolean matches(MockVerificationToken token, String merchantId, PaymentCustomerId paymentCustomerId,
            PaymentMethodId paymentMethodId, MockVerification verification);
}
