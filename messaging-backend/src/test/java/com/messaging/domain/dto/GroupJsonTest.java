package com.messaging.domain.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.messaging.domain.dto.response.GroupResponse;
import com.messaging.domain.dto.response.GroupMemberResponse;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class GroupJsonTest {
    @Test void adminFlagsUseAndroidContractNames() {
        var mapper = new ObjectMapper();
        var group = mapper.valueToTree(GroupResponse.builder().isAdmin(true).isCleared(true).isDeleted(true).build());
        assertThat(group.path("isAdmin").asBoolean()).isTrue();
        assertThat(group.path("isCleared").asBoolean()).isTrue();
        assertThat(group.path("isDeleted").asBoolean()).isTrue();
        assertThat(group.has("admin")).isFalse();
        var member = mapper.valueToTree(GroupMemberResponse.builder().isAdmin(true).build());
        assertThat(member.path("isAdmin").asBoolean()).isTrue();
    }
}
