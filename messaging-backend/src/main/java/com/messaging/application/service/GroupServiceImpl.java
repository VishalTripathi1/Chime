package com.messaging.application.service;

import com.messaging.domain.dto.request.GroupCreateRequest;
import com.messaging.domain.dto.request.GroupUpdateRequest;
import com.messaging.domain.dto.response.GroupMemberResponse;
import com.messaging.domain.dto.response.GroupResponse;
import com.messaging.domain.dto.response.UserResponse;
import com.messaging.domain.entity.ChatUserPreference;
import com.messaging.domain.entity.Group;
import com.messaging.domain.entity.GroupMember;
import com.messaging.domain.entity.User;
import com.messaging.infrastructure.repository.ChatUserPreferenceRepository;
import com.messaging.infrastructure.repository.GroupMemberRepository;
import com.messaging.infrastructure.repository.GroupRepository;
import com.messaging.infrastructure.repository.UserRepository;
import com.messaging.presentation.exception.BadRequestException;
import com.messaging.presentation.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * GroupServiceImpl - Implementation of GroupService interface
 */
@Service
@RequiredArgsConstructor
public class GroupServiceImpl implements GroupService {

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final ChatUserPreferenceRepository chatUserPreferenceRepository;

    @Override
    @Transactional
    public GroupResponse createGroup(Long creatorId, GroupCreateRequest request) {
        User creator = userRepository.findById(creatorId)
                .orElseThrow(() -> new ResourceNotFoundException("Creator user not found"));

        // A "group" of just the creator isn't a group - nothing enforced this before, so you
        // could create one with zero other members. Members can still be removed down to 2
        // total afterward (removeMember() has no floor), this only guards creation itself.
        java.util.Set<Long> distinctOtherMemberIds = request.getMemberUserIds() == null
                ? java.util.Set.of()
                : request.getMemberUserIds().stream()
                        .filter(id -> id != null && !id.equals(creatorId))
                        .collect(Collectors.toSet());
        if (distinctOtherMemberIds.size() < 2) {
            throw new BadRequestException("A group needs at least 2 other members besides yourself");
        }

        if (request.getGroupName() == null) throw new BadRequestException("Group name is required");
        validateDetails(request.getGroupName(), request.getDescription());
        if (distinctOtherMemberIds.size() > 99) throw new BadRequestException("Groups support up to 100 members");
        List<User> invited = userRepository.findAllById(distinctOtherMemberIds);
        if (invited.size() != distinctOtherMemberIds.size()) throw new BadRequestException("One or more members no longer exist");
        Group group = Group.builder()
                .groupName(request.getGroupName().trim())
                .description(request.getDescription())
                .createdBy(creator)
                .isActive(true)
                .members(new ArrayList<>())
                .build();

        Group savedGroup = groupRepository.save(group);

        GroupMember creatorMember = GroupMember.builder()
                .group(savedGroup)
                .user(creator)
                .role(GroupMember.MemberRole.ADMIN)
                .build();
        groupMemberRepository.save(creatorMember);
        savedGroup.getMembers().add(creatorMember);

        for (User user : invited) {
            GroupMember member = GroupMember.builder().group(savedGroup).user(user)
                    .role(GroupMember.MemberRole.MEMBER).build();
            groupMemberRepository.save(member);
            savedGroup.getMembers().add(member);
        }

        return mapToResponse(savedGroup, creatorId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GroupResponse> getUserGroups(Long userId, int page, int size) {
        // Previously always used findUserGroups(), which never looked at ChatUserPreference at
        // all - clearing or deleting a group (see MessageServiceImpl.clearChat/deleteChat) had
        // nowhere to take effect, so the group just stayed in this list forever, unlike a
        // private chat which does disappear once cleared/deleted.
        return mapToSummaries(groupRepository.findUserGroupsExcludingHidden(userId, PageRequest.of(page, Math.min(size, 100))).getContent(), userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GroupResponse> getClearedGroups(Long userId, int page, int size) {
        return mapToSummaries(groupRepository.findClearedUserGroups(userId, PageRequest.of(page, Math.min(size, 100))).getContent(), userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GroupResponse> getDeletedGroups(Long userId, int page, int size) {
        return mapToSummaries(groupRepository.findDeletedUserGroups(userId, PageRequest.of(page, Math.min(size, 100))).getContent(), userId);
    }

    @Override
    @Transactional(readOnly = true)
    public GroupResponse getGroupDetails(Long requesterId, Long groupId) {
        Group group = groupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));
        requireMember(groupId, requesterId);
        return mapToResponse(group, requesterId);
    }

    @Override
    @Transactional
    public void addMembers(Long requesterId, Long groupId, List<Long> userIds) {
        Group group = lockGroup(groupId);
        requireAdmin(groupId, requesterId);
        if (userIds == null || userIds.isEmpty()) throw new BadRequestException("Choose at least one member");
        var existing = groupMemberRepository.findMemberIdsByGroupId(groupId);
        var ids = userIds.stream().filter(java.util.Objects::nonNull).distinct()
                .filter(id -> !existing.contains(id)).toList();
        if (existing.size() + ids.size() > 100) throw new BadRequestException("Groups support up to 100 members");
        var users = userRepository.findAllById(ids);
        if (users.size() != ids.size()) throw new BadRequestException("One or more members no longer exist");
        for (User user : users) groupMemberRepository.save(GroupMember.builder()
                .group(group).user(user).role(GroupMember.MemberRole.MEMBER).build());
    }

    @Override
    @Transactional
    public void setMemberAdmin(Long requesterId, Long groupId, Long userId, boolean admin) {
        lockGroup(groupId);
        requireAdmin(groupId, requesterId);
        GroupMember member = requireMember(groupId, userId);
        if (!admin && member.getRole() == GroupMember.MemberRole.ADMIN &&
                groupMemberRepository.findByGroupId(groupId).stream()
                        .filter(m -> m.getRole() == GroupMember.MemberRole.ADMIN).count() == 1) {
            throw new BadRequestException("Choose another admin before removing the last admin");
        }
        member.setRole(admin ? GroupMember.MemberRole.ADMIN : GroupMember.MemberRole.MEMBER);
        groupMemberRepository.save(member);
    }

    @Override
    @Transactional
    public void removeMember(Long requesterId, Long groupId, Long userId) {
        Group group = lockGroup(groupId);
        if (!requesterId.equals(userId)) requireAdmin(groupId, requesterId);
        GroupMember leaving = requireMember(groupId, userId);
        var remaining = groupMemberRepository.findByGroupId(groupId).stream()
                .filter(m -> !m.getUser().getId().equals(userId)).toList();
        // A group must remain manageable when its last admin leaves.
        if (leaving.getRole() == GroupMember.MemberRole.ADMIN && !remaining.isEmpty()
                && remaining.stream().noneMatch(m -> m.getRole() == GroupMember.MemberRole.ADMIN)) {
            GroupMember successor = remaining.stream().min(java.util.Comparator.comparing(GroupMember::getId)).orElseThrow();
            successor.setRole(GroupMember.MemberRole.ADMIN);
            groupMemberRepository.save(successor);
        }
        groupMemberRepository.delete(leaving);
        if (remaining.isEmpty()) { group.setIsActive(false); groupRepository.save(group); }
    }

    @Override
    @Transactional
    public void deleteGroup(Long requesterId, Long groupId) {
        Group group = lockGroup(groupId);
        requireAdmin(groupId, requesterId);
        // Keep the group row for message foreign keys, but revoke every membership.
        // History, search and sending all require membership.
        groupMemberRepository.deleteAll(groupMemberRepository.findByGroupId(groupId));
        group.setIsActive(false);
        groupRepository.save(group);
    }

    private Group lockGroup(Long groupId) {
        return groupRepository.findForUpdate(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Group not found"));
    }

    private void requireAdmin(Long groupId, Long userId) {
        if (requireMember(groupId, userId).getRole() != GroupMember.MemberRole.ADMIN)
            throw new BadRequestException("Only group admins can manage this group");
    }

    private void validateDetails(String name, String description) {
        if (name != null && (name.isBlank() || name.trim().length() > 100))
            throw new BadRequestException("Group name must contain 1 to 100 characters");
        if (description != null && description.length() > 1000)
            throw new BadRequestException("Description cannot exceed 1000 characters");
    }

    /**
     * Confirms the given user is actually a member of the group before letting them view its
     * details or manage its membership. Previously these endpoints had no authorization check
     * at all - any authenticated user who knew (or guessed) a groupId could view any group's
     * details, add arbitrary members to it, or remove members from it, regardless of whether
     * they belonged to that group.
     */
    private GroupMember requireMember(Long groupId, Long userId) {
        return groupMemberRepository.findByGroupIdAndUserId(groupId, userId)
                .orElseThrow(() -> new BadRequestException("You are not a member of this group"));
    }

    // Inbox reads use bounded, batched metadata; full rosters are fetched on demand.
    private List<GroupResponse> mapToSummaries(List<Group> groups, Long userId) {
        if (groups.isEmpty()) return List.of();
        var ids = groups.stream().map(Group::getId).toList();
        var counts = new java.util.HashMap<Long, Long>();
        for (Object[] row : groupMemberRepository.countByGroupIds(ids))
            counts.put((Long) row[0], ((Number) row[1]).longValue());
        var roles = new java.util.HashMap<Long, GroupMember.MemberRole>();
        for (Object[] row : groupMemberRepository.findRolesByUserAndGroupIds(userId, ids))
            roles.put((Long) row[0], (GroupMember.MemberRole) row[1]);
        var flags = new java.util.HashMap<Long, Object[]>();
        for (Object[] row : chatUserPreferenceRepository.findPreferenceRowsByUserIdAndChatIds(
                userId, ids.stream().map(id -> -id).toList())) flags.put(-(Long) row[0], row);
        return groups.stream().map(group -> {
            Object[] preference = flags.get(group.getId());
            return GroupResponse.builder().id(group.getId()).groupName(group.getGroupName())
                    .description(group.getDescription()).groupImageUrl(group.getGroupImageUrl())
                    .createdByUserId(group.getCreatedBy() == null ? null : group.getCreatedBy().getId())
                    .createdAt(group.getCreatedAt()).memberCount(counts.getOrDefault(group.getId(), 0L))
                    .isAdmin(roles.get(group.getId()) == GroupMember.MemberRole.ADMIN)
                    .isCleared(preference != null && Boolean.TRUE.equals(preference[3]))
                    .isDeleted(preference != null && Boolean.TRUE.equals(preference[4]))
                    .members(List.of()).build();
        }).toList();
    }

    private GroupResponse mapToResponse(Group group, Long userId) {
        List<GroupMember> members = groupMemberRepository.findWithUsersByGroupId(group.getId());
        long memberCount = members.size();
        // Preferences for a group live at -groupId, see clearChat()/deleteChat() in
        // MessageServiceImpl for why the id is negated.
        Optional<ChatUserPreference> preference =
                chatUserPreferenceRepository.findByChatIdAndUserId(-group.getId(), userId);
        boolean viewerIsAdmin = members.stream()
                .anyMatch(m -> m.getUser().getId().equals(userId) && m.getRole() == GroupMember.MemberRole.ADMIN);
        return GroupResponse.builder()
                .id(group.getId())
                .groupName(group.getGroupName())
                .description(group.getDescription())
                .groupImageUrl(group.getGroupImageUrl())
                .createdByUserId(group.getCreatedBy() != null ? group.getCreatedBy().getId() : null)
                .createdAt(group.getCreatedAt())
                .memberCount(memberCount)
                .isAdmin(viewerIsAdmin)
                .isCleared(preference.map(p -> Boolean.TRUE.equals(p.getIsCleared())).orElse(false))
                .isDeleted(preference.map(p -> Boolean.TRUE.equals(p.getDeleted())).orElse(false))
                .members(members.stream().map(member -> GroupMemberResponse.builder()
                    .user(UserResponse.builder()
                        .id(member.getUser().getId())
                        .username(member.getUser().getUsername())
                        .email(member.getUser().getEmail())
                        .displayName(member.getUser().getUsername())
                        .build())
                    .isAdmin(member.getRole() == GroupMember.MemberRole.ADMIN)
                    .build()).collect(Collectors.toList()))
                .build();
    }

    @Override
    @Transactional
    public GroupResponse updateGroup(Long requesterId, Long groupId, GroupUpdateRequest request) {
        validateDetails(request.getGroupName(), request.getDescription());
        Group group = lockGroup(groupId);
        GroupMember requesterMembership = requireMember(groupId, requesterId);
        if (requesterMembership.getRole() != GroupMember.MemberRole.ADMIN) {
            throw new BadRequestException("Only group admins can edit this group");
        }
        if (request.getGroupName() != null) {
            if (request.getGroupName().isBlank()) {
                throw new BadRequestException("Group name cannot be empty");
            }
            group.setGroupName(request.getGroupName().trim());
        }
        if (request.getDescription() != null) {
            group.setDescription(request.getDescription());
        }
        Group saved = groupRepository.save(group);
        return mapToResponse(saved, requesterId);
    }
}