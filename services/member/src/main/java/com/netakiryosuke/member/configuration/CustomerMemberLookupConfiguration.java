package com.netakiryosuke.member.configuration;

import com.netakiryosuke.member.application.service.CustomerMemberLookup;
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
class CustomerMemberLookupConfiguration {
    @Bean
    @RequestScope
    CustomerMemberLookup customerMemberLookup(AuthenticatedIdentityProvider identityProvider,
            MemberIdentityLinkRepository identityRepository, MemberRepository memberRepository,
            PlatformTransactionManager transactionManager) {
        return new CustomerMemberLookup(identityProvider, identityRepository, memberRepository, transactionManager);
    }
}
