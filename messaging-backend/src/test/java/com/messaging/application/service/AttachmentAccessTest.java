package com.messaging.application.service;

import com.messaging.domain.entity.*;
import com.messaging.infrastructure.repository.*;
import com.messaging.presentation.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest @Import(AttachmentAccessService.class)
class AttachmentAccessTest {
    @Autowired AttachmentAccessService access;
    @Autowired UserRepository users;
    @Autowired ChatRepository chats;
    @Autowired GroupRepository groups;
    @Autowired GroupMemberRepository members;
    @Autowired MessageRepository messages;
    @Autowired AttachmentRepository attachments;
    User user(String name) { return users.save(User.builder().username(name).email(name+"@test.com").passwordHash("test").isActive(true).build()); }
    void attach(User sender, Chat chat, Group group, String path) {
        var msg = messages.save(Message.builder().sender(sender).chat(chat).group(group).messageType(Message.MessageType.IMAGE).isDeleted(false).isEdited(false).build());
        attachments.saveAndFlush(Attachment.builder().message(msg).filePath(path).fileName("test.jpg").isDownloaded(false).build());
    }
    @Test void exactKnownUrlIsLimitedToParticipantsAndCannotBeClaimedByOutsider() {
        var alice = user("alice"); var bob = user("bob"); var stranger = user("stranger");
        String path = AttachmentAccessService.path("known.jpg");
        access.register(path, alice.getId());
        assertTrue(access.canRead(path, alice.getId()));
        assertFalse(access.canRead(path, bob.getId()));
        assertFalse(access.canRead(path, null));
        assertThrows(BadRequestException.class, () -> access.requireOwnedUpload(path, stranger.getId()));
        var chat = chats.save(Chat.builder().user1(alice).user2(bob).build());
        attach(alice, chat, null, path);
        assertTrue(access.canRead(path, alice.getId()));
        assertTrue(access.canRead(path, bob.getId()));
        assertFalse(access.canRead(path, stranger.getId()));
        assertThrows(BadRequestException.class, () -> access.requireOwnedUpload(path, bob.getId()));
    }
    @Test void legacyGroupFilesUseMembershipAndRemovalRevokesAccess() {
        var alice = user("groupAlice"); var bob = user("groupBob");
        var group = groups.save(Group.builder().groupName("Private").createdBy(alice).isActive(true).build());
        var member = members.saveAndFlush(GroupMember.builder().user(bob).group(group).role(GroupMember.MemberRole.MEMBER).build());
        String path = AttachmentAccessService.path("legacy.jpg");
        attach(alice, null, group, path);
        assertTrue(access.canRead(path, bob.getId()));
        assertFalse(access.canRead(path, alice.getId()));
        members.delete(member); members.flush();
        assertFalse(access.canRead(path, bob.getId()));
        assertFalse(access.canRead(AttachmentAccessService.path("unknown.jpg"), bob.getId()));
    }
}
