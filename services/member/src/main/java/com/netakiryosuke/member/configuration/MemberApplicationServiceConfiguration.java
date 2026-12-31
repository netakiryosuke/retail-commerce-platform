package com.netakiryosuke.member.configuration;

import com.netakiryosuke.member.application.service.MemberApplicationService;
import com.netakiryosuke.member.domain.repository.MemberIdentityLinkRepository;
import com.netakiryosuke.member.domain.repository.MemberRepository;
import com.netakiryosuke.member.security.AuthenticatedIdentityProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.annotation.RequestScope;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "member.security.customer", name = "issuer")
class MemberApplicationServiceConfiguration {
    @Bean
    @RequestScope
    MemberApplicationService memberApplicationService(AuthenticatedIdentityProvider authenticatedIdentityProvider,
            MemberIdentityLinkRepository memberIdentityLinkRepository, MemberRepository memberRepository,
            PlatformTransactionManager transactionManager) {
        return new MemberApplicationService(authenticatedIdentityProvider, memberIdentityLinkRepository,
                memberRepository, transactionManager);
    }
}
