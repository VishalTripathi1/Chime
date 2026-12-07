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
    @Autowired com.messaging.infrastructure.repository.GroupRepository groups;
    @Autowired com.messaging.infrastructure.repository.MessageRepository messages;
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
                .satisfies(group -> {
                    assertThat(group.getMemberCount()).isEqualTo(3);
                    assertThat(group.getMembers()).isEmpty();
                });
        assertThat(service.getGroupDetails(owner.getId(), created.getId()).getMembers()).hasSize(3);
        preferences.save(ChatUserPreference.builder().chatId(-created.getId()).user(owner)
                .isCleared(true).deleted(true).build());
        assertThat(service.getClearedGroups(owner.getId(), 0, 20)).singleElement()
                .satisfies(group -> {
                    assertThat(group.getMemberCount()).isEqualTo(3);
                    assertThat(group.getMembers()).isEmpty();
                });
        assertThat(service.getDeletedGroups(owner.getId(), 0, 20)).singleElement()
                .satisfies(group -> {
                    assertThat(group.getMemberCount()).isEqualTo(3);
                    assertThat(group.getMembers()).isEmpty();
                });
    }

    @Test
    void memberManagementEnforcesPermissionsAndKeepsAnAdmin() {
        User owner = user("ownerRoles");
        User member = user("memberRoles");
        User third = user("thirdRoles");
        User invitee = user("inviteeRoles");
        var request = new GroupCreateRequest("Roles", "Description", List.of(member.getId(), third.getId(), third.getId()));
        var group = service.createGroup(owner.getId(), request);
        assertThat(group.getMembers()).hasSize(3);
        org.junit.jupiter.api.Assertions.assertThrows(com.messaging.presentation.exception.BadRequestException.class,
                () -> service.addMembers(member.getId(), group.getId(), List.of(invitee.getId())));
        service.addMembers(owner.getId(), group.getId(), List.of(invitee.getId(), invitee.getId()));
        assertThat(service.getGroupDetails(owner.getId(), group.getId()).getMembers()).hasSize(4);
        org.junit.jupiter.api.Assertions.assertThrows(com.messaging.presentation.exception.BadRequestException.class,
                () -> service.setMemberAdmin(owner.getId(), group.getId(), owner.getId(), false));
        service.setMemberAdmin(owner.getId(), group.getId(), member.getId(), true);
        service.setMemberAdmin(owner.getId(), group.getId(), owner.getId(), false);
        org.junit.jupiter.api.Assertions.assertThrows(com.messaging.presentation.exception.BadRequestException.class,
                () -> service.removeMember(owner.getId(), group.getId(), third.getId()));
        service.removeMember(member.getId(), group.getId(), member.getId());
        assertThat(service.getGroupDetails(owner.getId(), group.getId()).getMembers())
                .anyMatch(com.messaging.domain.dto.response.GroupMemberResponse::isAdmin);
    }

    @Test
    void onlyAdminsCanCloseGroupAndEveryMembershipIsRevoked() {
        User admin = user("deleteAdmin");
        User member = user("deleteMember");
        User third = user("deleteThird");
        var group = service.createGroup(admin.getId(), new GroupCreateRequest("Delete me", "", List.of(member.getId(), third.getId())));
        org.junit.jupiter.api.Assertions.assertThrows(com.messaging.presentation.exception.BadRequestException.class,
                () -> service.deleteGroup(member.getId(), group.getId()));
        assertThat(service.getGroupDetails(member.getId(), group.getId()).getMemberCount()).isEqualTo(3);
        service.deleteGroup(admin.getId(), group.getId());
        assertThat(groups.findById(group.getId()).orElseThrow().getIsActive()).isFalse();
        for (User formerMember : List.of(admin, member, third)) {
            assertThat(messages.isUserInGroup(group.getId(), formerMember.getId())).isFalse();
            assertThat(service.getUserGroups(formerMember.getId(), 0, 20)).isEmpty();
            org.junit.jupiter.api.Assertions.assertThrows(com.messaging.presentation.exception.BadRequestException.class,
                    () -> service.getGroupDetails(formerMember.getId(), group.getId()));
        }
        org.junit.jupiter.api.Assertions.assertThrows(com.messaging.presentation.exception.BadRequestException.class,
                () -> service.addMembers(admin.getId(), group.getId(), List.of(member.getId())));
    }

    private User user(String name) {
        return users.save(User.builder().username(name).email(name + "@example.com")
                .passwordHash("test-only").isActive(true).build());
    }
}
