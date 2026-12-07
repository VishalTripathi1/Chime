package com.messaging.application.service;

import com.messaging.domain.dto.request.GroupCreateRequest;
import com.messaging.domain.entity.User;
import com.messaging.domain.entity.ChatUserPreference;
import com.messaging.infrastructure.repository.UserRepository;
import com.messaging.infrastructure.repository.ChatUserPreferenceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = "spring.jpa.open-in-view=false")
@Import(GroupServiceImpl.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class GroupReadIntegrationTest {
    @Autowired GroupService service;
    @Autowired UserRepository users;
    @Autowired ChatUserPreferenceRepository preferences;

    @Test
    void groupResponsesLoadMembersOutsideTheRepositoryTransaction() {
        User owner = user("groupowner");
        User member = user("groupmember");
        User third = user("groupthird");
        var request = new GroupCreateRequest();
        request.setGroupName("Regression group");
        request.setMemberUserIds(List.of(member.getId(), third.getId()));
        var created = service.createGroup(owner.getId(), request);
        assertThat(service.getUserGroups(owner.getId(), 0, 20)).singleElement()
                .satisfies(group -> assertThat(group.getMembers()).hasSize(3));
        assertThat(service.getGroupDetails(owner.getId(), created.getId()).getMembers()).hasSize(3);
        preferences.save(ChatUserPreference.builder().chatId(-created.getId()).user(owner)
                .isCleared(true).deleted(true).build());
        assertThat(service.getClearedGroups(owner.getId(), 0, 20)).singleElement()
                .satisfies(group -> assertThat(group.getMembers()).hasSize(3));
        assertThat(service.getDeletedGroups(owner.getId(), 0, 20)).singleElement()
                .satisfies(group -> assertThat(group.getMembers()).hasSize(3));
    }

    private User user(String name) {
        return users.save(User.builder().username(name).email(name + "@example.com")
                .passwordHash("test-only").isActive(true).build());
    }
}
