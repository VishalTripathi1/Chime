package com.messaging.application.service;

import com.messaging.domain.entity.Group;
import com.messaging.domain.entity.GroupMember;
import com.messaging.domain.entity.User;
import com.messaging.domain.entity.Chat;
import com.messaging.infrastructure.repository.*;
import com.messaging.presentation.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MessageServiceImplTest {

    @Mock private ChatRepository chatRepository;
    @Mock private MessageRepository messageRepository;
    @Mock private UserRepository userRepository;
    @Mock private UserProfileRepository userProfileRepository;
    @Mock private DeliveryStatusRepository deliveryStatusRepository;
    @Mock private ReadReceiptRepository readReceiptRepository;
    @Mock private GroupRepository groupRepository;
    @Mock private AttachmentRepository attachmentRepository;
    @Mock private MessageReactionRepository messageReactionRepository;
    @Mock private GroupMemberRepository groupMemberRepository;
    @Mock private ChatUserPreferenceRepository chatUserPreferenceRepository;
    @Mock private UserSettingsRepository userSettingsRepository;
    @Mock private BlockedUserRepository blockedUserRepository;
    @Mock private PushNotificationService pushNotificationService;

    @InjectMocks
    private MessageServiceImpl messageService;

    @Test
    void deleteChat_groupAdminOnlyHidesOwnConversation() {
        Long adminId = 2L;
        Long groupId = 5L;
        User creator = User.builder().id(1L).username("creator").build();
        User admin = User.builder().id(adminId).username("admin").build();
        Group group = Group.builder().id(groupId).groupName("Ops").createdBy(creator).build();
        GroupMember adminMembership = GroupMember.builder().group(group).user(admin).role(GroupMember.MemberRole.ADMIN).build();

        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(groupMemberRepository.findByGroupIdAndUserId(groupId, adminId)).thenReturn(Optional.of(adminMembership));
        when(chatUserPreferenceRepository.findByChatIdAndUserId(-groupId, adminId)).thenReturn(Optional.empty());
        when(userRepository.getReferenceById(adminId)).thenReturn(admin);

        assertDoesNotThrow(() -> messageService.deleteChat(adminId, -groupId));

        // Should create and save a ChatUserPreference with deleted=true
        verify(chatUserPreferenceRepository).findByChatIdAndUserId(-groupId, adminId);
        verify(chatUserPreferenceRepository).save(argThat(preference ->
            preference.getChatId().equals(-groupId) &&
            preference.getUser().getId().equals(adminId) &&
            preference.getDeleted() == true));

        // Should NOT delete messages or group
        verify(messageRepository, never()).deleteByGroupId(anyLong());
        verify(groupRepository, never()).delete(any());
    }
    @Test
    void closedGroupRejectsFormerMembersEditingOrDeletingMessages() {
        var author = User.builder().id(7L).build();
        var group = Group.builder().id(10L).isActive(false).build();
        var message = com.messaging.domain.entity.Message.builder().id(20L).sender(author).group(group).build();
        when(messageRepository.findById(20L)).thenReturn(Optional.of(message));
        when(messageRepository.isUserInGroup(10L, 7L)).thenReturn(false);
        assertThrows(BadRequestException.class, () -> messageService.editMessage(7L, 20L, "changed"));
        assertThrows(BadRequestException.class, () -> messageService.deleteMessage(7L, 20L));
        verify(messageRepository, never()).save(any());
    }
}
