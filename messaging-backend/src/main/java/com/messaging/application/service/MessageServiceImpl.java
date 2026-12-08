package com.messaging.application.service;

import com.messaging.domain.dto.request.MessageRequest;
import com.messaging.domain.dto.response.ChatResponse;
import com.messaging.domain.dto.response.MessageResponse;
import com.messaging.domain.dto.response.ReactionResponse;
import com.messaging.domain.dto.response.UserResponse;
import com.messaging.domain.entity.*;
import com.messaging.infrastructure.repository.*;
import com.messaging.presentation.exception.BadRequestException;
import com.messaging.presentation.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * MessageServiceImpl - Implements message and chat operations
 */
@Service
@RequiredArgsConstructor
public class MessageServiceImpl implements MessageService {

    private final ChatRepository chatRepository;
    private final MessageRepository messageRepository;
    private final UserRepository userRepository;
    private final UserProfileRepository userProfileRepository;
    private final DeliveryStatusRepository deliveryStatusRepository;
    private final ReadReceiptRepository readReceiptRepository;
    private final GroupRepository groupRepository;
    private final AttachmentRepository attachmentRepository;
    private final AttachmentAccessService attachmentAccessService;
    private final MessageReactionRepository messageReactionRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final ChatUserPreferenceRepository chatUserPreferenceRepository;
    private final UserSettingsRepository userSettingsRepository;
    private final BlockedUserRepository blockedUserRepository;
    private final PushNotificationService pushNotificationService;

    @Override
    @Transactional
    public ChatResponse getOrCreateChat(Long userId, Long otherUserId) {
        if (userId.equals(otherUserId)) {
            throw new BadRequestException("You cannot start a chat with yourself");
        }
        
        User user1 = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));
        User user2 = userRepository.findById(otherUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + otherUserId));

        // Order users by ID to ensure single chat row per pair
        User firstUser = userId < otherUserId ? user1 : user2;
        User secondUser = userId < otherUserId ? user2 : user1;

        Chat chat = chatRepository.findChatBetweenUsers(firstUser.getId(), secondUser.getId())
                .orElseGet(() -> {
                    // Two requests for the same pair arriving together - a double tap on a search
                    // result, or both participants opening the conversation at the same moment -
                    // each miss the lookup above and each try to insert. The ID ordering only
                    // keeps the columns consistent; on its own it does not stop a second row, so
                    // the pair ended up with two chats and each device wrote its messages into a
                    // different one. insertIfAbsent leans on the database's unique index to let
                    // whichever request loses the race quietly no-op, then both re-read the one
                    // surviving row. The re-read cannot come back empty: ON CONFLICT waits on the
                    // other transaction and sees its row once it commits.
                    chatRepository.insertIfAbsent(firstUser.getId(), secondUser.getId());
                    return chatRepository.findChatBetweenUsers(firstUser.getId(), secondUser.getId())
                            .orElseThrow(() -> new IllegalStateException(
                                    "Chat row absent immediately after insert for users "
                                            + firstUser.getId() + " and " + secondUser.getId()));
                });

        return mapToChatResponse(chat, userId);
    }

    @Override
    @Transactional
    public List<ChatResponse> getUserChats(Long userId, int page, int size) {
        // This was previously @Transactional(readOnly = true), but mapToChatResponse() below
        // can call chatRepository.save(chat) to backfill a missing lastMessageId - a write
        // inside a read-only transaction, which silently no-ops or throws depending on the JDBC
        // driver. Since mapToChatResponse now also does the real work of resolving per-user
        // pin/archive state, this method genuinely needs write access.
        Pageable pageable = PageRequest.of(page, size);
        return mapToChatResponses(
                chatRepository.findUserChatsExcludingArchived(userId, pageable).getContent(), userId);
    }

    @Override
    @Transactional
    public List<ChatResponse> getArchivedChats(Long userId, int page, int size) {
        // Archiving a chat previously made it vanish permanently - there was no endpoint to list
        // archived chats at all, so there was no way to ever find or unarchive one again.
        //
        // Not readOnly, for the same reason getUserChats isn't: mapToChatResponses can save() a chat
        // to backfill a missing lastMessageId, and a write in a read-only transaction either silently
        // does nothing or throws, depending on the driver.
        Pageable pageable = PageRequest.of(page, size);
        return mapToChatResponses(
                chatRepository.findArchivedUserChats(userId, pageable).getContent(), userId);
    }

    @Override
    @Transactional
    public List<ChatResponse> getClearedChats(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        return mapToChatResponses(
                chatRepository.findClearedUserChats(userId, pageable).getContent(), userId);
    }

    @Override
    @Transactional
    public List<ChatResponse> getDeletedChats(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        return mapToChatResponses(
                chatRepository.findDeletedUserChats(userId, pageable).getContent(), userId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isBlocked(Long blockerId, Long targetUserId) {
        if (blockerId == null || targetUserId == null || blockerId.equals(targetUserId)) {
            return false;
        }
        return blockedUserRepository.existsByBlockerIdAndBlockedId(blockerId, targetUserId);
    }

    @Override
    @Transactional
    public boolean blockUser(Long blockerId, Long targetUserId) {
        if (blockerId == null || targetUserId == null || blockerId.equals(targetUserId)) {
            return false;
        }
        User blocker = userRepository.findById(blockerId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + blockerId));
        User blocked = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + targetUserId));

        if (blockedUserRepository.existsByBlockerIdAndBlockedId(blockerId, targetUserId)) {
            return true;
        }

        blockedUserRepository.save(BlockedUser.builder()
                .blocker(blocker)
                .blocked(blocked)
                .build());

        // sendMessage() only marks a message BLOCKED at the moment it's created, by checking
        // whether the recipient already has the sender blocked. That covers messages sent AFTER
        // this block, but says nothing about anything targetUserId already sent that's still
        // sitting there PENDING (blockerId simply hadn't come online/opened the chat yet) -
        // without this, that older message would deliver and get read completely normally the
        // next time blockerId reconnects, blocked or not, since nothing else revisits an
        // already-created PENDING row. Freezing it here, at block time, closes that gap.
        List<DeliveryStatus> alreadyPending = deliveryStatusRepository.findByRecipientIdAndSenderIdAndStatus(
                blockerId, targetUserId, DeliveryStatus.DeliveryStatusType.PENDING);
        for (DeliveryStatus status : alreadyPending) {
            status.setStatus(DeliveryStatus.DeliveryStatusType.BLOCKED);
        }
        deliveryStatusRepository.saveAll(alreadyPending);

        return true;
    }

    @Override
    @Transactional
    public boolean unblockUser(Long blockerId, Long targetUserId) {
        if (blockerId == null || targetUserId == null || blockerId.equals(targetUserId)) {
            return false;
        }
        blockedUserRepository.deleteByBlockerIdAndBlockedId(blockerId, targetUserId);
        return true;
    }

    @Override
    @Transactional
    public MessageResponse sendMessage(Long senderId, MessageRequest request) {
        User sender = userRepository.findById(senderId)
                .orElseThrow(() -> new ResourceNotFoundException("Sender not found"));

        if (request.getRecipientId() != null && isBlocked(senderId, request.getRecipientId())) {
            throw new BadRequestException("You cannot send messages to a blocked user");
        }

        if (request.getChatId() != null) {
            Chat chat = chatRepository.findById(request.getChatId())
                    .orElseThrow(() -> new ResourceNotFoundException("Chat not found"));
            if (chat.getUser1() != null && chat.getUser2() != null) {
                Long otherUserId = chat.getUser1().getId().equals(senderId) ? chat.getUser2().getId() : chat.getUser1().getId();
                if (isBlocked(senderId, otherUserId)) {
                    throw new BadRequestException("You cannot send messages to a blocked user");
                }
            }
        }

        // A message to someone who has blocked you used to be rejected outright (400, nothing
        // saved) - which is why it rendered with no tick at all rather than the single "sent"
        // tick it should permanently sit at. It's allowed through now; sendMessage() marks the
        // recipient's DeliveryStatus as BLOCKED below instead, which - unlike rejecting the
        // request - keeps behaving correctly even after the recipient unblocks the sender later
        // (see markChatAsRead/markMessageAsDelivered for why that distinction matters).

        // No validation existed at all: empty/blank text messages were accepted and there was
        // no length cap (a client bug or malicious request could store an arbitrarily large
        // blob). messageType itself is already a strongly-typed enum (Message.MessageType), so
        // Jackson rejects any value outside {TEXT, IMAGE, VIDEO, DOCUMENT, VOICE, REACTION}
        // before this method is ever reached - no separate check needed for that part.
        if (request.getMessageType() == null) {
            throw new BadRequestException("messageType is required");
        }
        if (request.getMessageType() == Message.MessageType.TEXT) {
            if (request.getMessageText() == null || request.getMessageText().trim().isEmpty()) {
                throw new BadRequestException("Message text cannot be empty");
            }
        }
        if (request.getMessageText() != null && request.getMessageText().length() > 5000) {
            throw new BadRequestException("Message text cannot exceed 5000 characters");
        }

        Chat chat = null;
        Group group = null;

        if (request.getGroupId() != null) {
            group = groupRepository.findForUpdate(request.getGroupId())
                    .orElseThrow(() -> new ResourceNotFoundException("Group not found"));
            if (groupMemberRepository.findByGroupIdAndUserId(group.getId(), senderId).isEmpty()) {
                throw new BadRequestException("You are not a member of this group");
            }
        } else if (request.getChatId() != null) {
            chat = chatRepository.findById(request.getChatId())
                    .orElseThrow(() -> new ResourceNotFoundException("Chat not found"));
            ensureChatParticipant(chat, senderId);
        } else if (request.getRecipientId() != null) {
            ChatResponse chatResponse = getOrCreateChat(senderId, request.getRecipientId());
            chat = chatRepository.findById(chatResponse.getId()).orElse(null);
        } else {
            throw new BadRequestException("Must specify chatId, groupId, or recipientId");
        }

        if (request.getAttachmentPath() != null) {
            attachmentAccessService.requireOwnedUpload(request.getAttachmentPath(), senderId);
        }
        Message message = Message.builder()
                .chat(chat)
                .group(group)
                .sender(sender)
                .messageText(request.getMessageText())
                .messageType(request.getMessageType())
                .isEdited(false)
                .isDeleted(false)
                .build();

        Message savedMessage = messageRepository.save(message);

        if (request.getAttachmentPath() != null) {
            Attachment attachment = Attachment.builder()
                    .message(savedMessage)
                    .fileName(request.getAttachmentFileName() != null ? request.getAttachmentFileName() : "file")
                    .filePath(request.getAttachmentPath())
                    .fileType(request.getAttachmentFileType())
                    .fileSize(request.getAttachmentFileSize())
                    .mimeType(request.getAttachmentFileType())
                    .isDownloaded(false)
                    .build();
            attachmentRepository.save(attachment);
        }

        // Update last message in the chat
        if (chat != null) {
            chat.setLastMessageId(savedMessage.getId());
            chat.setLastMessageAt(savedMessage.getCreatedAt());
            chatRepository.save(chat);

            // clearChat()/deleteChat() only ever set a flag - nothing ever cleared it back, so a
            // chat stayed hidden from getUserChats() forever even after fresh messages came in,
            // and the sender's own "delete then message again" flow left them stuck the same
            // way. A brand new message is exactly the point a hidden conversation should
            // reappear, on both sides, the way WhatsApp/Telegram bring a chat back to the top of
            // the list the moment there's new activity in it.
            revivePreferenceIfHidden(chat.getId(), senderId);
            Long otherUserId = chat.getUser1().getId().equals(senderId) ? chat.getUser2().getId() : chat.getUser1().getId();
            revivePreferenceIfHidden(chat.getId(), otherUserId);
        } else if (group != null) {
            revivePreferenceIfHidden(-group.getId(), senderId);
            for (GroupMember member : groupMemberRepository.findByGroupId(group.getId())) {
                if (!member.getUser().getId().equals(senderId)) {
                    revivePreferenceIfHidden(-group.getId(), member.getUser().getId());
                }
            }
        }

        // Generate initial delivery status for recipients
        if (chat != null) {
            User recipient = chat.getUser1().getId().equals(senderId) ? chat.getUser2() : chat.getUser1();

            // If the recipient currently has this sender blocked, mark the row BLOCKED instead
            // of PENDING right from creation. Unlike gating on isBlocked() at read/delivery time
            // alone, this stays true forever regardless of a later unblock - markMessageAsDelivered
            // and markChatAsRead both check for it, so a message sent during a block never
            // becomes delivered/read even after the block is lifted (deliveredToByMessageId in
            // mapToMessageResponses only ever matches DELIVERED rows, so this also naturally
            // keeps rendering as a single "sent" tick with no extra client-side handling needed).
            boolean recipientHasSenderBlocked = isBlocked(recipient.getId(), senderId);
            deliveryStatusRepository.save(DeliveryStatus.builder()
                    .message(savedMessage)
                    .recipient(recipient)
                    .status(recipientHasSenderBlocked
                            ? DeliveryStatus.DeliveryStatusType.BLOCKED
                            : DeliveryStatus.DeliveryStatusType.PENDING)
                    .build());

            // Archived chats should be silenced, the same way muting works in every other chat
            // app - previously a push fired unconditionally regardless of archive state. Blocked
            // senders are silenced the same way: no notification, no matter what, matching
            // "I did not get a notification" being the one part of this that already worked -
            // that only held before because the whole send used to be rejected outright.
            boolean recipientArchivedThisChat = chatUserPreferenceRepository
                    .findByChatIdAndUserId(chat.getId(), recipient.getId())
                    .map(p -> Boolean.TRUE.equals(p.getIsArchived()))
                    .orElse(false);
            if (!recipientArchivedThisChat && !recipientHasSenderBlocked) {
                pushNotificationService.sendPushNotification(
                        recipient.getId(),
                        getUserDisplayName(sender),
                        notificationText(savedMessage),
                        Map.of(
                                "chatId", chat.getId().toString(),
                                "type", "CHAT_MESSAGE"
                        )
                );
            }
        } else if (group != null) {
            // Delivery-status tracking for group messages previously didn't exist at all - only
            // private-chat messages got a DeliveryStatus row, so mapToMessageResponse() had no
            // way to compute anything but the hardcoded default "SENT" for every group message,
            // and group ticks never progressed to DELIVERED/READ.
            List<GroupMember> members = groupMemberRepository.findByGroupId(group.getId());
            for (GroupMember member : members) {
                if (!member.getUser().getId().equals(senderId)) {
                    deliveryStatusRepository.save(DeliveryStatus.builder()
                            .message(savedMessage)
                            .recipient(member.getUser())
                            .status(DeliveryStatus.DeliveryStatusType.PENDING)
                            .build());

                    pushNotificationService.sendPushNotification(
                            member.getUser().getId(),
                            group.getGroupName() + " (" + getUserDisplayName(sender) + ")",
                            notificationText(savedMessage),
                            Map.of(
                                    "groupId", group.getId().toString(),
                                    "type", "GROUP_MESSAGE"
                            )
                    );
                }
            }
        }

        return mapToMessageResponse(savedMessage);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MessageResponse> getChatMessages(Long userId, Long chatId, int page, int size) {
        // These endpoints previously took chatId/groupId straight from the URL with no check
        // that the caller was actually a participant - any authenticated user could read any
        // chat's or group's message history just by guessing/incrementing the ID. The
        // isUserInChat/isUserInGroup queries already existed in MessageRepository but were
        // never called from anywhere.
        if (!messageRepository.isUserInChat(chatId, userId)) {
            throw new BadRequestException("You are not a participant of this chat");
        }
        Pageable pageable = PageRequest.of(page, size);
        // mapToMessageResponses, not one mapToMessageResponse per row: the per-message version ran
        // about five queries each, which is why a long history took seconds to come back.
        List<Message> messages = messageRepository.findChatMessages(chatId, pageable).getContent();
        messages = filterMessagesHiddenByPreference(messages, chatId, userId);
        return mapToMessageResponses(messages);
    }

    /**
     * A new message is exactly the moment a previously cleared/deleted chat or group should
     * become visible in the list again. This only resets the isCleared/deleted flags that decide
     * list visibility - it deliberately leaves clearedAt/deletedAt untouched. Those timestamps
     * are the permanent cutoff filterMessagesHiddenByPreference() uses to keep old, cleared
     * history hidden; resetting them here was a bug in an earlier version of this method - it
     * wiped the cutoff the moment a single new message arrived, which brought every old
     * "cleared" message back at once instead of just showing the new one.
     */
    private void revivePreferenceIfHidden(Long chatOrGroupId, Long userId) {
        chatUserPreferenceRepository.findByChatIdAndUserId(chatOrGroupId, userId).ifPresent(preference -> {
            boolean changed = false;
            if (Boolean.TRUE.equals(preference.getIsCleared())) {
                preference.setIsCleared(false);
                changed = true;
            }
            if (Boolean.TRUE.equals(preference.getDeleted())) {
                preference.setDeleted(false);
                changed = true;
            }
            if (changed) {
                chatUserPreferenceRepository.save(preference);
            }
        });
    }

    /**
     * Clear/delete chat only ever set a boolean on ChatUserPreference - nothing compared a
     * message's createdAt against anything, so the full history came right back the next time
     * the chat (or a fresh insertIfAbsent chat/group) was opened. This hides everything sent at
     * or before whichever of clearedAt/deletedAt is most recent for this user, while leaving
     * messages that arrive afterward visible - matching WhatsApp/Telegram's "clear chat" and
     * "delete chat" behavior instead of a one-time, permanently-stuck wipe.
     */
    private List<Message> filterMessagesHiddenByPreference(List<Message> messages, Long chatOrGroupId, Long userId) {
        Optional<ChatUserPreference> preferenceOpt =
                chatUserPreferenceRepository.findByChatIdAndUserId(chatOrGroupId, userId);
        if (preferenceOpt.isEmpty()) {
            return messages;
        }
        ChatUserPreference preference = preferenceOpt.get();
        LocalDateTime cutoff = null;
        if (preference.getClearedAt() != null) {
            cutoff = preference.getClearedAt();
        }
        if (preference.getDeletedAt() != null
                && (cutoff == null || preference.getDeletedAt().isAfter(cutoff))) {
            cutoff = preference.getDeletedAt();
        }
        if (cutoff == null) {
            return messages;
        }
        final LocalDateTime finalCutoff = cutoff;
        return messages.stream()
                .filter(m -> m.getCreatedAt() != null && m.getCreatedAt().isAfter(finalCutoff))
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<MessageResponse> getGroupMessages(Long userId, Long groupId, int page, int size) {
        if (!messageRepository.isUserInGroup(groupId, userId)) {
            throw new BadRequestException("You are not a member of this group");
        }
        Pageable pageable = PageRequest.of(page, size);
        List<Message> messages = messageRepository.findGroupMessages(groupId, pageable).getContent();
        // Group preferences are keyed on -groupId, see clearChat()/deleteChat().
        messages = filterMessagesHiddenByPreference(messages, -groupId, userId);
        return mapToMessageResponses(messages);
    }

    @Override
    @Transactional
    public void markChatAsRead(Long userId, Long chatId) {
        List<Message> unreadMessages;
        if (chatId < 0) {
            // markChatAsRead() never had a group branch at all - chatRepository.findById()
            // immediately threw "Chat not found" for any negative id, so a group's messages
            // could never get a ReadReceipt created for them, ever. That's the whole reason group
            // ticks could never progress past "delivered": the aggregate-across-members check
            // further down (see mapToMessageResponses) was correctly written, it just never had
            // any reader data to work with.
            Long groupId = -chatId;
            if (groupMemberRepository.findByGroupIdAndUserId(groupId, userId).isEmpty()) {
                throw new BadRequestException("You are not a member of this group");
            }
            unreadMessages = messageRepository.findUnreadMessagesInGroup(groupId, userId);
        } else {
            Chat chat = chatRepository.findById(chatId)
                    .orElseThrow(() -> new ResourceNotFoundException("Chat not found"));
            ensureChatParticipant(chat, userId);
            unreadMessages = messageRepository.findUnreadMessagesInChat(chatId, userId);
        }

        for (Message message : unreadMessages) {
            // Two separate reasons to skip a read receipt here:
            // 1. isBlocked(userId, sender) - userId currently has this sender blocked right now,
            //    e.g. an older message that arrived before the block existed and is still
            //    unread. Once unblocked, this stops applying and the message can be read
            //    normally.
            // 2. The message's own DeliveryStatus was recorded as BLOCKED at send time (see
            //    sendMessage()) - it was sent *during* a block. That has to stay permanent even
            //    after unblocking, or the whole point of blocking someone gets undone the moment
            //    they're unblocked and every message they sent while blocked suddenly reads as
            //    delivered/seen.
            if (isBlocked(userId, message.getSender().getId())
                    || deliveryStatusRepository.findByMessageIdAndRecipientId(message.getId(), userId)
                            .map(s -> s.getStatus() == DeliveryStatus.DeliveryStatusType.BLOCKED)
                            .orElse(false)) {
                continue;
            }
            // The query excludes existing receipts, but retain this guard so concurrent REST
            // and WebSocket read events cannot violate the database uniqueness constraint.
            if (readReceiptRepository.findByMessageIdAndUserId(message.getId(), userId).isEmpty()) {
                readReceiptRepository.save(ReadReceipt.builder()
                        .message(message)
                        .user(userRepository.getReferenceById(userId))
                        .build());
            }
        }
    }

    @Override
    @Transactional
    public void markMessageAsDelivered(Long userId, Long messageId) {
        Optional<DeliveryStatus> optionalStatus = deliveryStatusRepository
                .findByMessageIdAndRecipientId(messageId, userId);

        if (optionalStatus.isPresent()) {
            DeliveryStatus status = optionalStatus.get();
            // Same reasoning as markChatAsRead: userId (the recipient) having the sender
            // blocked means this message should sit there un-acknowledged from the sender's
            // point of view - never progressing past "sent".
            if (status.getStatus() == DeliveryStatus.DeliveryStatusType.PENDING
                    && !isBlocked(userId, status.getMessage().getSender().getId())) {
                status.setStatus(DeliveryStatus.DeliveryStatusType.DELIVERED);
                status.setDeliveredAt(LocalDateTime.now());
                deliveryStatusRepository.save(status);
            }
        }
    }

    private ChatResponse mapToChatResponse(Chat chat, Long currentUserId) {
        return mapToChatResponses(List.of(chat), currentUserId).get(0);
    }

    /**
     * Maps the chat list with a fixed number of queries instead of roughly nine per chat.
     *
     * <p>Opening the app was slow for the same reason opening a conversation was: each chat looked up
     * the other participant's profile, then its last message, then that message's attachment,
     * reactions, read receipt, delivery status and the recipient's read-receipt setting, then its own
     * unread count and pin/archive row. Twenty chats came to something like 180 sequential round trips
     * to a remote database before the first row could be drawn.
     *
     * <p>All of it is now fetched per page: the profiles together, the last messages together (and
     * mapped by {@link #mapToMessageResponses}, which batches internally), the unread counts as one
     * grouped query, the preferences as one more.
     */
    private List<ChatResponse> mapToChatResponses(List<Chat> chats, Long currentUserId) {
        if (chats == null || chats.isEmpty()) {
            return new java.util.ArrayList<>();
        }

        List<Long> chatIds = chats.stream().map(Chat::getId).collect(Collectors.toList());

        // Which participant is "the other one", read straight off the chats' foreign-key columns:
        // chat.getUser1().getId() would initialise two lazy proxies per chat instead.
        Map<Long, Long> otherUserIdByChatId = new java.util.HashMap<>();
        for (Object[] row : chatRepository.findParticipantIdRowsByChatIds(chatIds)) {
            Long user1Id = (Long) row[1];
            Long user2Id = (Long) row[2];
            otherUserIdByChatId.put((Long) row[0], currentUserId.equals(user1Id) ? user2Id : user1Id);
        }

        Map<Long, User> userById = userRepository
                .findAllById(new java.util.HashSet<>(otherUserIdByChatId.values()))
                .stream()
                .collect(Collectors.toMap(User::getId, u -> u));

        Map<Long, User> otherUserByChatId = new java.util.HashMap<>();
        for (Chat chat : chats) {
            Long otherUserId = otherUserIdByChatId.get(chat.getId());
            User otherUser = otherUserId != null ? userById.get(otherUserId) : null;
            if (otherUser == null) {
                // Nothing should be able to get here - the ids came from these very rows - but a chat
                // whose participant went missing is not worth failing the whole list over.
                otherUser = chat.getUser1().getId().equals(currentUserId) ? chat.getUser2() : chat.getUser1();
            }
            otherUserByChatId.put(chat.getId(), otherUser);
        }

        java.util.Set<Long> otherUserIds = otherUserByChatId.values().stream()
                .map(User::getId)
                .collect(Collectors.toSet());
        Map<Long, UserProfile> profileByUserId = new java.util.HashMap<>();
        for (Object[] row : userProfileRepository.findProfileRowsByUserIds(otherUserIds)) {
            profileByUserId.put((Long) row[0], (UserProfile) row[1]);
        }

        // Last messages: one findAllById for every chat that already knows its lastMessageId, then a
        // single-row lookup only for the chats that don't. That backfill path stays per-chat because
        // it also writes the id back, and it runs at most once per chat ever.
        List<Long> knownLastMessageIds = chats.stream()
                .map(Chat::getLastMessageId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toList());

        List<Message> lastMessages = knownLastMessageIds.isEmpty()
                ? new java.util.ArrayList<>()
                : new java.util.ArrayList<>(messageRepository.findAllById(knownLastMessageIds));

        for (Chat chat : chats) {
            boolean resolved = chat.getLastMessageId() != null
                    && lastMessages.stream().anyMatch(m -> m.getId().equals(chat.getLastMessageId()));
            if (resolved) {
                continue;
            }
            // Either the chat never recorded a lastMessageId, or it points at a row that no longer
            // exists. Both are repaired here, as before.
            List<Message> latest = messageRepository
                    .findChatMessages(chat.getId(), PageRequest.of(0, 1)).getContent();
            if (!latest.isEmpty()) {
                Message latestMsg = latest.get(0);
                lastMessages.add(latestMsg);
                chat.setLastMessageId(latestMsg.getId());
                chat.setLastMessageAt(latestMsg.getCreatedAt());
                chatRepository.save(chat);
            }
        }

        // One batch for every last message on the page, however it was found.
        Map<Long, MessageResponse> lastMessageById = new java.util.HashMap<>();
        for (MessageResponse response : mapToMessageResponses(lastMessages)) {
            lastMessageById.put(response.getId(), response);
        }

        Map<Long, Integer> unreadByChatId = new java.util.HashMap<>();
        for (Object[] row : readReceiptRepository.countUnreadMessagesInChats(chatIds, currentUserId)) {
            unreadByChatId.put((Long) row[0], ((Number) row[1]).intValue());
        }

        // Pin/archive/clear/delete state is per-user (see ChatUserPreference) - a chat pinned, archived,
// cleared or deleted by one participant must not affect what the other participant sees.
// Absence of a preference row (the common case) means "not pinned, not archived, not cleared, not deleted",
// and the batch query simply returns no row for those chats.
        Map<Long, Boolean> pinnedByChatId = new java.util.HashMap<>();
        Map<Long, Boolean> archivedByChatId = new java.util.HashMap<>();
        Map<Long, Boolean> clearedByChatId = new java.util.HashMap<>();
        Map<Long, Boolean> deletedByChatId = new java.util.HashMap<>();
        Map<Long, LocalDateTime> hiddenCutoffByChatId = new java.util.HashMap<>();
        for (Object[] row : chatUserPreferenceRepository
                .findPreferenceRowsByUserIdAndChatIds(currentUserId, chatIds)) {
            Long rowChatId = (Long) row[0];
            pinnedByChatId.put(rowChatId, Boolean.TRUE.equals(row[1]));
            archivedByChatId.put(rowChatId, Boolean.TRUE.equals(row[2]));
            clearedByChatId.put(rowChatId, Boolean.TRUE.equals(row[3]));
            deletedByChatId.put(rowChatId, Boolean.TRUE.equals(row[4]));
            LocalDateTime clearedAt = (LocalDateTime) row[5];
            LocalDateTime deletedAt = (LocalDateTime) row[6];
            LocalDateTime cutoff = clearedAt;
            if (deletedAt != null && (cutoff == null || deletedAt.isAfter(cutoff))) {
                cutoff = deletedAt;
            }
            if (cutoff != null) {
                hiddenCutoffByChatId.put(rowChatId, cutoff);
            }
        }

        // One batch lookup instead of an isBlocked() call per chat.
        java.util.Set<Long> blockedByMe = new java.util.HashSet<>(
                blockedUserRepository.findBlockedUserIdsByBlockerId(currentUserId));

        List<ChatResponse> responses = new java.util.ArrayList<>(chats.size());
        for (Chat chat : chats) {
            User otherUser = otherUserByChatId.get(chat.getId());
            MessageResponse lastMessageDto = chat.getLastMessageId() != null
                    ? lastMessageById.get(chat.getLastMessageId())
                    : null;
            // chat.lastMessageId/lastMessageAt are shared across both participants, so without
            // this check a chat this user cleared or deleted still showed its old, supposedly-
            // hidden last message as the list preview - the conversation itself was just blank
            // inside, but the outside still gave away what it used to say.
            LocalDateTime hiddenCutoff = hiddenCutoffByChatId.get(chat.getId());
            if (lastMessageDto != null && hiddenCutoff != null
                    && lastMessageDto.getCreatedAt() != null
                    && !lastMessageDto.getCreatedAt().isAfter(hiddenCutoff)) {
                lastMessageDto = null;
            }

            responses.add(ChatResponse.builder()
                    .id(chat.getId())
                    .otherUser(mapToUserResponse(otherUser, profileByUserId.get(otherUser.getId())))
                    .lastMessage(lastMessageDto)
                    .isPinned(Boolean.TRUE.equals(pinnedByChatId.get(chat.getId())))
                    .isArchived(Boolean.TRUE.equals(archivedByChatId.get(chat.getId())))
                    .isCleared(Boolean.TRUE.equals(clearedByChatId.get(chat.getId())))
                    .isDeleted(Boolean.TRUE.equals(deletedByChatId.get(chat.getId())))
                    .isBlockedByMe(blockedByMe.contains(otherUser.getId()))
                    .unreadCount(unreadByChatId.getOrDefault(chat.getId(), 0))
                    .build());
        }

        return responses;
    }

    private MessageResponse mapToMessageResponse(Message message) {
        // Deliberately delegates rather than keeping a second implementation: every field, and in
        // particular the delivery-status rules, must read identically whether one message or a whole
        // page is being mapped. A batch of one costs the same handful of queries this method used to
        // run inline.
        return mapToMessageResponses(List.of(message)).get(0);
    }

    /**
     * Maps a whole page of messages with a fixed number of queries instead of a handful per message.
     *
     * <p>This is what made opening a conversation slow. Mapped one at a time, each message ran its own
     * attachment lookup, reaction lookup, read-receipt lookup, delivery-status lookup and settings
     * lookup - about five round trips each, so a hundred-message page was some five hundred queries
     * against a remote Postgres, and a group message multiplied the receipt and delivery lookups by
     * the number of members again. None of it was slow in itself; it was all latency, several hundred
     * sequential round trips of it, which is why history took seconds to appear while the message
     * text had been sitting in the database the whole time.
     *
     * <p>Everything the page needs is now fetched up front, once, keyed by message id, and the
     * per-message work is pure in-memory lookup. Settings and group membership are memoised across
     * the page because a conversation has one recipient or one member list, not one per message.
     */
    private List<MessageResponse> mapToMessageResponses(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return new java.util.ArrayList<>();
        }

        List<Long> messageIds = messages.stream().map(Message::getId).collect(Collectors.toList());

        // First attachment per message - findAttachmentRowsByMessageIds orders by id, and putIfAbsent
        // therefore keeps the same one the old attachments.get(0) picked.
        Map<Long, Object[]> attachmentByMessageId = new java.util.HashMap<>();
        for (Object[] row : attachmentRepository.findAttachmentRowsByMessageIds(messageIds)) {
            attachmentByMessageId.putIfAbsent((Long) row[0], row);
        }

        Map<Long, List<ReactionResponse>> reactionsByMessageId = new java.util.HashMap<>();
        for (Object[] row : messageReactionRepository.findReactionRowsByMessageIds(messageIds)) {
            reactionsByMessageId
                    .computeIfAbsent((Long) row[0], id -> new java.util.ArrayList<>())
                    .add(ReactionResponse.builder()
                            .userId((Long) row[1])
                            .username((String) row[2])
                            .reaction((String) row[3])
                            .build());
        }

        Map<Long, java.util.Set<Long>> readersByMessageId = new java.util.HashMap<>();
        for (Object[] row : readReceiptRepository.findReaderIdsByMessageIds(messageIds)) {
            readersByMessageId
                    .computeIfAbsent((Long) row[0], id -> new java.util.HashSet<>())
                    .add((Long) row[1]);
        }

        Map<Long, java.util.Set<Long>> deliveredToByMessageId = new java.util.HashMap<>();
        for (Object[] row : deliveryStatusRepository.findRecipientIdsByMessageIdsAndStatus(
                messageIds, DeliveryStatus.DeliveryStatusType.DELIVERED)) {
            deliveredToByMessageId
                    .computeIfAbsent((Long) row[0], id -> new java.util.HashSet<>())
                    .add((Long) row[1]);
        }

        // Who each private message was sent to, resolved once. Both chat participants are lazy
        // associations, so this dereferences at most one chat and two users per conversation on the
        // page rather than per message - and it lets every read-receipt setting below be fetched in a
        // single query instead of one per recipient.
        Map<Long, Long> recipientIdByMessageId = new java.util.HashMap<>();
        for (Message message : messages) {
            if (message.getChat() != null) {
                Long senderId = message.getSender().getId();
                Long user1Id = message.getChat().getUser1().getId();
                recipientIdByMessageId.put(message.getId(),
                        user1Id.equals(senderId) ? message.getChat().getUser2().getId() : user1Id);
            }
        }

        // showReadReceipts existed as a setting but was never checked - the sender always saw a
        // "read" tick regardless of whether the recipient had disabled read receipts for themselves.
        // Internal unread-count tracking still relies on the ReadReceipt row existing (see
        // countUnreadMessagesInChat) so we keep creating it either way - only the status *reported
        // back to the sender* is capped at DELIVERED when the reader opted out, which is the actual
        // privacy behavior this setting is meant to provide.
        Map<Long, Boolean> showsReadReceiptsByUserId = new java.util.HashMap<>();
        if (!recipientIdByMessageId.isEmpty()) {
            for (Object[] row : userSettingsRepository.findShowReadReceiptsRowsByUserIds(
                    new java.util.HashSet<>(recipientIdByMessageId.values()))) {
                showsReadReceiptsByUserId.put((Long) row[0], !Boolean.FALSE.equals(row[1]));
            }
        }

        // Memoised rather than batched: a page belongs to one group in every case except a search
        // across conversations, so this is a single query in practice. Cached unfiltered, because
        // different members send different messages and each one has to drop its own sender.
        Map<Long, List<Long>> memberIdsByGroupId = new java.util.HashMap<>();

        List<MessageResponse> responses = new java.util.ArrayList<>(messages.size());
        for (Message message : messages) {
            Long messageId = message.getId();

            String attachmentPath = null;
            String attachmentFileName = null;
            String attachmentFileType = null;
            Long attachmentFileSize = null;

            if (!Boolean.TRUE.equals(message.getIsDeleted())) {
                Object[] attachment = attachmentByMessageId.get(messageId);
                if (attachment != null) {
                    attachmentPath = (String) attachment[1];
                    attachmentFileName = (String) attachment[2];
                    attachmentFileType = (String) attachment[3];
                    attachmentFileSize = (Long) attachment[4];
                }
            }

            List<ReactionResponse> reactionsList =
                    reactionsByMessageId.getOrDefault(messageId, java.util.Collections.emptyList());

            java.util.Set<Long> readers =
                    readersByMessageId.getOrDefault(messageId, java.util.Collections.emptySet());
            java.util.Set<Long> deliveredTo =
                    deliveredToByMessageId.getOrDefault(messageId, java.util.Collections.emptySet());

            Long senderId = message.getSender().getId();
            String statusStr = "SENT";

            Long recipientId = recipientIdByMessageId.get(messageId);
            if (recipientId != null) {
                // Absent from the map means no settings row at all, which is the default: enabled.
                boolean recipientShowsReadReceipts =
                        !Boolean.FALSE.equals(showsReadReceiptsByUserId.get(recipientId));

                if (readers.contains(recipientId) && recipientShowsReadReceipts) {
                    statusStr = "READ";
                } else if (deliveredTo.contains(recipientId)) {
                    statusStr = "DELIVERED";
                }
            } else if (message.getGroup() != null) {
                // Group messages previously always defaulted to "SENT" - mapToMessageResponse only
                // ever computed a real status for private chats (message.getChat() != null). Now
                // that sendMessage() also creates DeliveryStatus rows per group member, aggregate
                // across every other member: READ only once everyone has read it, DELIVERED once
                // everyone has received it, otherwise SENT. This mirrors how WhatsApp-style group
                // ticks behave; a full per-member read breakdown is a separate, larger feature.
                //
                // The membership is cached for the whole page but the sender is filtered per message,
                // since different members send different messages in the same group.
                List<Long> allMemberIds = memberIdsByGroupId.computeIfAbsent(
                        message.getGroup().getId(),
                        groupMemberRepository::findMemberIdsByGroupId);

                List<Long> otherMemberIds = allMemberIds.stream()
                        .filter(id -> !id.equals(senderId))
                        .collect(Collectors.toList());

                if (!otherMemberIds.isEmpty()) {
                    if (readers.containsAll(otherMemberIds)) {
                        statusStr = "READ";
                    } else if (deliveredTo.containsAll(otherMemberIds)) {
                        statusStr = "DELIVERED";
                    }
                }
            }

            responses.add(MessageResponse.builder()
                    .id(message.getId())
                    .chatId(message.getChat() != null ? message.getChat().getId() : null)
                    .groupId(message.getGroup() != null ? message.getGroup().getId() : null)
                    .senderId(senderId)
                    .senderUsername(message.getSender().getUsername())
                    // Always derive the tombstone text from the deletion flag. This also repairs
                    // any historical rows that were marked deleted before the message text update
                    // was introduced, so every client sees the same placeholder after a sync.
                    .messageText(Boolean.TRUE.equals(message.getIsDeleted()) ? "This message was deleted" : message.getMessageText())
                    .messageType(message.getMessageType())
                    .isEdited(message.getIsEdited())
                    .editedAt(message.getEditedAt())
                    .isDeleted(message.getIsDeleted())
                    .createdAt(message.getCreatedAt())
                    .attachmentPath(attachmentPath)
                    .attachmentFileName(attachmentFileName)
                    .attachmentFileType(attachmentFileType)
                    .attachmentFileSize(attachmentFileSize)
                    .reactions(reactionsList)
                    .deliveryStatus(statusStr)
                    .build());
        }

        return responses;
    }

    private UserResponse mapToUserResponse(User user) {
        return mapToUserResponse(user, userProfileRepository.findByUserId(user.getId()).orElse(null));
    }

    /**
     * Builds the user DTO from a profile the caller already has, so a list of chats doesn't run one
     * profile lookup per row. {@code profile} may be null - a user without a profile row falls back to
     * their username, exactly as before.
     */
    private UserResponse mapToUserResponse(User user, UserProfile profile) {
        return UserResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .displayName(profile != null ? profile.getDisplayName() : user.getUsername())
                .bio(profile != null ? profile.getBio() : null)
                .profilePictureUrl(profile != null ? profile.getProfilePictureUrl() : null)
                .status(profile != null && profile.getStatus() != null ? profile.getStatus().name() : "OFFLINE")
                .lastSeen(profile != null ? profile.getLastSeen() : null)
                .isVerified(profile != null ? profile.getIsVerified() : false)
                .createdAt(user.getCreatedAt())
                .updatedAt(user.getUpdatedAt())
                .build();
    }

    @Override
    @Transactional
    public MessageResponse editMessage(Long userId, Long messageId, String newText) {
        Message message = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found"));
        if (message.getGroup() != null) ensureConversationMember(message, userId);
        if (!message.getSender().getId().equals(userId)) {
            throw new BadRequestException("You can only edit your own messages");
        }
        if (message.getMessageType() != Message.MessageType.TEXT ||
                !attachmentRepository.findByMessageId(messageId).isEmpty()) {
            throw new BadRequestException("Photo and voice messages cannot be edited");
        }
        if (message.getCreatedAt() == null ||
                message.getCreatedAt().isBefore(LocalDateTime.now().minusHours(24))) {
            throw new BadRequestException("Messages can only be edited within 24 hours");
        }
        if (newText == null || newText.trim().isEmpty() || newText.length() > 5000) {
            throw new BadRequestException("Edited message must contain 1 to 5000 characters");
        }
        message.setMessageText(newText);
        message.setIsEdited(true);
        message.setEditedAt(LocalDateTime.now());
        Message savedMessage = messageRepository.save(message);

        // An edit replaces what the message says, so anyone who had already read it has now read
        // something that is no longer there - the edit has to come back to their attention the same
        // way a new message would.
        //
        // Dropping their read receipts is the whole mechanism. Unread counts are *derived* from the
        // absence of a receipt (see ReadReceiptRepository.countUnreadMessagesInChat), so removing
        // the row makes the message unread again with no extra state and no schema change, and
        // markChatAsRead() recreates it when they next open the conversation.
        //
        // Deleted one at a time through the existing finder rather than as a bulk JPQL delete, so the
        // removals go through the persistence context and Hibernate's own caches stay consistent with
        // the database. Recipient counts here are one (private) or the group's membership, so the
        // extra queries are cheap. mapToMessageResponses() below reads receipts with a JPQL query,
        // which auto-flushes these deletes first and therefore sees the message as unread again -
        // which is the point: the sender's tick has to drop back out of "read".
        List<Long> recipientIds = otherParticipantIds(savedMessage, userId);
        for (Long recipientId : recipientIds) {
            readReceiptRepository.findByMessageIdAndUserId(savedMessage.getId(), recipientId)
                    .ifPresent(readReceiptRepository::delete);
        }

        MessageResponse response = mapToMessageResponse(savedMessage);
        // Editing a deleted message leaves it reading "This message was deleted" on every client,
        // so there is nothing worth waking anyone up for.
        if (!Boolean.TRUE.equals(savedMessage.getIsDeleted())) {
            pushMessageChange(savedMessage, userId, recipientIds, "MESSAGE_EDITED",
                    "Edited: " + excerpt(newText));
        }
        return response;
    }

    /**
     * Everybody in this message's conversation other than {@code actorId}: the other participant of
     * a private chat, or every group member but the actor.
     */
    private List<Long> otherParticipantIds(Message message, Long actorId) {
        if (message.getChat() != null) {
            Chat chat = message.getChat();
            Long otherId = chat.getUser1().getId().equals(actorId)
                    ? chat.getUser2().getId() : chat.getUser1().getId();
            return List.of(otherId);
        }
        if (message.getGroup() != null) {
            return groupMemberRepository.findMemberIdsByGroupId(message.getGroup().getId())
                    .stream()
                    .filter(id -> !id.equals(actorId))
                    .collect(Collectors.toList());
        }
        return List.of();
    }

    /**
     * Pushes a change to an existing message (an edit, a reaction) to the people who should hear
     * about it.
     *
     * <p>Deliberately mirrors the two push blocks in {@link #sendMessage}: a private-chat push is
     * titled with the actor's display name and is suppressed when the recipient has archived the
     * chat, which is how muting works here; a group push is titled "&lt;group&gt; (&lt;actor&gt;)"
     * and carries {@code groupId} instead of {@code chatId} so the client can resolve it to the
     * negative chat id it addresses groups by. {@code type} tells the client which conversation
     * field to read and is matched in MessagingFirebaseService.onMessageReceived.
     *
     * <p>The recipient's own notifications-enabled setting is enforced one level down, inside
     * {@link PushNotificationService#sendPushNotification}.
     */
    private void pushMessageChange(Message message, Long actorId, List<Long> recipientIds,
                                   String type, String body) {
        User actor = userRepository.findById(actorId).orElse(null);
        if (actor == null) {
            return;
        }
        Chat chat = message.getChat();
        Group group = message.getGroup();
        for (Long recipientId : recipientIds) {
            if (recipientId.equals(actorId)) {
                continue;
            }
            String title;
            Map<String, String> data;
            if (chat != null) {
                boolean recipientArchivedThisChat = chatUserPreferenceRepository
                        .findByChatIdAndUserId(chat.getId(), recipientId)
                        .map(p -> Boolean.TRUE.equals(p.getIsArchived()))
                        .orElse(false);
                if (recipientArchivedThisChat) {
                    continue;
                }
                title = getUserDisplayName(actor);
                data = Map.of("chatId", chat.getId().toString(), "type", type);
            } else if (group != null) {
                title = group.getGroupName() + " (" + getUserDisplayName(actor) + ")";
                data = Map.of("groupId", group.getId().toString(), "type", type);
            } else {
                continue;
            }
            pushNotificationService.sendPushNotification(recipientId, title, body, data);
        }
    }

    /**
     * A one-line, notification-sized version of a message body. Message text runs to 5000
     * characters and an FCM data payload is capped at 4KB, so quoting it whole risks the push being
     * rejected outright.
     */
    private String excerpt(String text) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 80 ? oneLine : oneLine.substring(0, 79) + "…";
    }

    private String notificationText(Message message) {
        return switch (message.getMessageType()) {
            case IMAGE -> "Photo";
            case VOICE -> "Voice message";
            case VIDEO -> "Video";
            case DOCUMENT -> "Document";
            default -> excerpt(message.getMessageText());
        };
    }

    @Override
    @Transactional
    public MessageResponse deleteMessage(Long userId, Long messageId) {
        Message message = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found"));
        if (message.getGroup() != null) ensureConversationMember(message, userId);
        if (!message.getSender().getId().equals(userId)) {
            throw new BadRequestException("You can only delete your own messages");
        }
        message.setIsDeleted(true);
        message.setMessageText("This message was deleted");
        // The entity has a deletedAt column but nothing ever populated it - it silently stayed
        // null forever regardless of when (or whether) a message was actually deleted.
        message.setDeletedAt(java.time.LocalDateTime.now());
        // Retain the message row as a deletion placeholder but remove its attachment metadata so
        // neither client can expose a deleted file through an old cached response.
        attachmentRepository.deleteAll(attachmentRepository.findByMessageId(messageId));
        MessageResponse response = mapToMessageResponse(messageRepository.save(message));
        response.setDeliveryStatus(null);
        List<Long> recipientIds = otherParticipantIds(message, userId);
        pushMessageChange(message, userId, recipientIds, "MESSAGE_DELETED", "This message was deleted");
        return response;
    }

    @Override
    @Transactional
    public void clearChat(Long userId, Long chatId) {
        if (chatId == null || chatId == 0L) {
            throw new BadRequestException("Invalid chat id");
        }

        if (chatId < 0) {
            Long groupId = -chatId;
            Group group = groupRepository.findById(groupId)
                    .orElseThrow(() -> new ResourceNotFoundException("Group not found: " + groupId));
            if (groupMemberRepository.findByGroupIdAndUserId(groupId, userId).isEmpty()) {
                throw new BadRequestException("You are not a member of this group");
            }
            // Store the group's id as negative, mirroring the app's own -groupId convention
            // (see ChatController/ChatViewModel). chat_id here is shared with real Chat ids,
            // which start their own sequence at 1 too - storing the group id as-is risks two
            // unrelated rows (a chat and a group with the same numeric id) colliding under the
            // (chat_id, user_id) unique constraint.
            ChatUserPreference preference = chatUserPreferenceRepository
                    .findByChatIdAndUserId(chatId, userId)
                    .orElseGet(() -> ChatUserPreference.builder()
                            .chatId(chatId)
                            .user(userRepository.getReferenceById(userId))
                            .build());
            preference.setIsCleared(true);
            preference.setClearedAt(java.time.LocalDateTime.now());
            chatUserPreferenceRepository.save(preference);
            return;
        }

        // For group operations, we don't need to validate chat existence
        ChatUserPreference preference = chatUserPreferenceRepository
                .findByChatIdAndUserId(chatId, userId)
                .orElseGet(() -> ChatUserPreference.builder()
                        .chatId(chatId)
                        .user(userRepository.getReferenceById(userId))
                        .build());
        preference.setIsCleared(true);
        preference.setClearedAt(java.time.LocalDateTime.now());
        chatUserPreferenceRepository.save(preference);

        // Reset last message info for this user's view
        // Note: We don't actually modify the chat entity here since lastMessageId/lastMessageAt
        // are shared across all users. The UI should handle cleared chats by not showing last message.
    }

    @Override
    @Transactional
    public void deleteChat(Long userId, Long chatId) {
        if (chatId == null || chatId == 0L) {
            throw new BadRequestException("Invalid chat id");
        }

        if (chatId < 0) {
            Long groupId = -chatId;
            Group group = groupRepository.findById(groupId)
                    .orElseThrow(() -> new ResourceNotFoundException("Group not found: " + groupId));
            if (groupMemberRepository.findByGroupIdAndUserId(groupId, userId).isEmpty()) {
                throw new BadRequestException("You are not a member of this group");
            }
            // See clearChat() above: keep the group id negative so it can't collide with a
            // real chat's id in this shared chat_id column.
            ChatUserPreference preference = chatUserPreferenceRepository
                    .findByChatIdAndUserId(chatId, userId)
                    .orElseGet(() -> ChatUserPreference.builder()
                            .chatId(chatId)
                            .user(userRepository.getReferenceById(userId))
                            .build());
            preference.setDeleted(true);
            preference.setDeletedAt(java.time.LocalDateTime.now());
            chatUserPreferenceRepository.save(preference);
            return;
        }

        // For group operations, we don't need to validate chat existence
        ChatUserPreference preference = chatUserPreferenceRepository
                .findByChatIdAndUserId(chatId, userId)
                .orElseGet(() -> ChatUserPreference.builder()
                        .chatId(chatId)
                        .user(userRepository.getReferenceById(userId))
                        .build());
        preference.setDeleted(true);
        preference.setDeletedAt(java.time.LocalDateTime.now());
        chatUserPreferenceRepository.save(preference);
    }

    private void deleteMessagesInChat(Long chatId) {
        List<Long> messageIds = messageRepository.findIdsByChatId(chatId);
        deleteDependentMessageRows(messageIds);
        messageRepository.deleteByChatId(chatId);
    }

    private void deleteMessagesInGroup(Long groupId) {
        List<Long> messageIds = messageRepository.findIdsByGroupId(groupId);
        deleteDependentMessageRows(messageIds);
        messageRepository.deleteByGroupId(groupId);
    }

    private void deleteDependentMessageRows(List<Long> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return;
        }
        attachmentRepository.deleteByMessageIds(messageIds);
        messageReactionRepository.deleteByMessageIds(messageIds);
        readReceiptRepository.deleteByMessageIds(messageIds);
        deliveryStatusRepository.deleteByMessageIds(messageIds);
    }

    @Override
    @Transactional
    public MessageResponse addOrUpdateReaction(Long userId, Long messageId, String reaction) {
        Message message = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found"));
        if (Boolean.TRUE.equals(message.getIsDeleted())) {
            throw new BadRequestException("Cannot react to a deleted message");
        }
        ensureConversationMember(message, userId);
        User user = userRepository.getReferenceById(userId);
        
        MessageReaction messageReaction = messageReactionRepository.findByMessageIdAndUserId(messageId, userId)
                .orElseGet(() -> MessageReaction.builder()
                        .message(message)
                        .user(user)
                        .build());
        
        messageReaction.setReaction(reaction);
        messageReactionRepository.save(messageReaction);

        // Only the message's author is told, in private chats and groups alike. Everyone else in a
        // group has no stake in who reacted to somebody else's message, and telling them turns one
        // popular message into a push per member per reaction.
        //
        // No unread bump to go with it, unlike an edit: a reaction doesn't change what the message
        // says, so a badge promising something new to read would be a lie. Removing a reaction is
        // silent too - see removeReaction.
        Long authorId = message.getSender().getId();
        boolean reactingToOwnMessage = authorId.equals(userId);
        if (!reactingToOwnMessage && !Boolean.TRUE.equals(message.getIsDeleted())) {
            pushMessageChange(message, userId, List.of(authorId), "MESSAGE_REACTION",
                    "Reacted " + reaction + " to: " + excerpt(message.getMessageText()));
        }
        return mapToMessageResponse(message);
    }

    @Override
    @Transactional
    public MessageResponse removeReaction(Long userId, Long messageId) {
        Message message = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found"));
        ensureConversationMember(message, userId);
        messageReactionRepository.findByMessageIdAndUserId(messageId, userId)
                .ifPresent(messageReactionRepository::delete);
        return mapToMessageResponse(message);
    }

    /**
     * Rejects anyone who is not in the conversation this message belongs to.
     *
     * <p>The reaction endpoints took a message id straight from the URL and never checked it, the
     * same hole {@link #getChatMessages} had: any authenticated user could react to any message just
     * by guessing an id. Harmless-looking until a reaction started notifying the message's author -
                    .messageText(notificationText(request.getMessageText()))
     * walking the id space. Reuses the isUserInChat/isUserInGroup queries already in
     * MessageRepository.
     */
    private void ensureConversationMember(Message message, Long userId) {
        if (message.getChat() != null) {
            if (!messageRepository.isUserInChat(message.getChat().getId(), userId)) {
                throw new BadRequestException("You are not a participant of this chat");
            }
        } else if (message.getGroup() != null) {
            if (!messageRepository.isUserInGroup(message.getGroup().getId(), userId)) {
                throw new BadRequestException("You are not a member of this group");
            }
        }
    }

    @Override
    @Transactional
    public ChatResponse togglePinChat(Long userId, Long chatId, boolean pinned) {
        Chat chat = chatRepository.findById(chatId)
                .orElseThrow(() -> new ResourceNotFoundException("Chat not found"));
        ensureChatParticipant(chat, userId);
        ChatUserPreference preference = chatUserPreferenceRepository.findByChatIdAndUserId(chatId, userId)
                .orElseGet(() -> ChatUserPreference.builder().chatId(chatId).user(userRepository.getReferenceById(userId)).build());
        preference.setIsPinned(pinned);
        chatUserPreferenceRepository.save(preference);
        return mapToChatResponse(chat, userId);
    }

    @Override
    @Transactional
    public ChatResponse toggleArchiveChat(Long userId, Long chatId, boolean archived) {
        Chat chat = chatRepository.findById(chatId)
                .orElseThrow(() -> new ResourceNotFoundException("Chat not found"));
        ensureChatParticipant(chat, userId);
        ChatUserPreference preference = chatUserPreferenceRepository.findByChatIdAndUserId(chatId, userId)
                .orElseGet(() -> ChatUserPreference.builder().chatId(chatId).user(userRepository.getReferenceById(userId)).build());
        preference.setIsArchived(archived);
        chatUserPreferenceRepository.save(preference);
        return mapToChatResponse(chat, userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MessageResponse> searchMessages(Long userId, String query, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        return mapToMessageResponses(
                messageRepository.searchMessages(userId, query, pageable).getContent());
    }

    private String getUserDisplayName(User user) {
        return userProfileRepository.findByUserId(user.getId())
                .map(UserProfile::getDisplayName)
                .orElse(user.getUsername());
    }

    private void ensureChatParticipant(Chat chat, Long userId) {
        if (!chat.getUser1().getId().equals(userId) && !chat.getUser2().getId().equals(userId)) {
            throw new BadRequestException("You are not a participant of this chat");
        }
    }
}
