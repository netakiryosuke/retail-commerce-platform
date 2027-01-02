package com.netakiryosuke.productmaster.infrastructure.repository;

import javax.sql.DataSource;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class JdbcBrandRepositoryTest {
    @Test
    @DisplayName("無制限・101件・未定義ソート・nullのページ指定をDBアクセス前に拒否する")
    void rejectsInvalidPages() {
        // Given
        DataSource dataSource = Mockito.mock(DataSource.class);
        JdbcBrandRepository repository = new JdbcBrandRepository(new NamedParameterJdbcTemplate(dataSource));

        // When・Then
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                repository.findByCodeAndNameContainingAndStatus(null, null, null, Pageable.unpaged()));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                repository.findByCodeAndNameContainingAndStatus(null, null, null, PageRequest.of(0, 101)));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                repository.findByCodeAndNameContainingAndStatus(null, null, null, PageRequest.of(0, 1, Sort.by("name"))));
        Assertions.assertThatIllegalArgumentException().isThrownBy(() ->
                repository.findByCodeAndNameContainingAndStatus(null, null, null, null));
        Mockito.verifyNoInteractions(dataSource);
    }
}
