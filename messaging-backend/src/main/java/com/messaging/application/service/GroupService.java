package com.messaging.application.service;

import com.messaging.domain.dto.request.GroupCreateRequest;
import com.messaging.domain.dto.response.GroupResponse;
import java.util.List;

/**
 * GroupService - Service layer interface for group chat actions and operations
 */
public interface GroupService {
    GroupResponse createGroup(Long creatorId, GroupCreateRequest request);
    
    List<GroupResponse> getUserGroups(Long userId, int page, int size);

    List<GroupResponse> getClearedGroups(Long userId, int page, int size);

    List<GroupResponse> getDeletedGroups(Long userId, int page, int size);

    GroupResponse updateGroup(Long requesterId, Long groupId, com.messaging.domain.dto.request.GroupUpdateRequest request);
    
    GroupResponse getGroupDetails(Long requesterId, Long groupId);
    
    void addMembers(Long requesterId, Long groupId, List<Long> userIds);
    
    void setMemberAdmin(Long requesterId, Long groupId, Long userId, boolean admin);

    void deleteGroup(Long requesterId, Long groupId);

    void removeMember(Long requesterId, Long groupId, Long userId);
}
