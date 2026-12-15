// Copyright (C) 2026 Ezequiel Martino
// SPDX-License-Identifier: AGPL-3.0-only
package com.tramo.backend.project.service;

import com.tramo.backend.exception.RequestErrorCode;
import com.tramo.backend.exception.RequestValidationException;
import com.tramo.backend.comment.repository.CommentRepository;
import com.tramo.backend.upload.ImageDeletionQueue;
import com.tramo.backend.subscription.service.SubscriptionService;
import com.tramo.backend.upload.R2Client;
import com.tramo.backend.exception.ResourceNotFoundException;
import com.tramo.backend.moderation.repository.CommentReportRepository;
import com.tramo.backend.moderation.repository.ProjectReportRepository;
import com.tramo.backend.notification.service.NotificationService;
import com.tramo.backend.tag.service.TagService;
import com.tramo.backend.upload.repository.EditorImageRepository;
import com.tramo.backend.upload.repository.UploadRecordRepository;
import com.tramo.backend.trail.entity.Item;
import com.tramo.backend.trail.entity.Trail;
import com.tramo.backend.trail.entity.TrailItem;
import com.tramo.backend.trail.repository.ItemImageReferenceRepository;
import com.tramo.backend.trail.repository.ItemRepository;
import com.tramo.backend.trail.repository.TrailItemRepository;
import com.tramo.backend.trail.repository.TrailRepository;
import com.tramo.backend.project.dto.ProjectImageDTO;
import com.tramo.backend.project.dto.ProjectRequestDTO;
import com.tramo.backend.project.dto.ProjectResponseDTO;
import com.tramo.backend.project.dto.ProjectStorageDTO;
import com.tramo.backend.project.dto.SetThumbnailRequestDTO;
import com.tramo.backend.project.entity.Project;
import com.tramo.backend.project.entity.ProjectMember;
import com.tramo.backend.project.entity.ProjectRole;
import com.tramo.backend.project.entity.ProjectThumbnailType;
import com.tramo.backend.project.entity.ProjectVisibility;
import com.tramo.backend.project.repository.ProjectBookmarkRepository;
import com.tramo.backend.project.repository.ProjectMemberRepository;
import com.tramo.backend.project.repository.ProjectRepository;
import com.tramo.backend.project.repository.ProjectSnapshotRepository;
import com.tramo.backend.project.repository.ProjectViewRepository;
import com.tramo.backend.project.repository.ProjectVoteRepository;
import com.tramo.backend.user.entity.User;
import jakarta.transaction.Transactional;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ProjectService {


    private final ProjectRepository projectRepository;
    private final TrailRepository trailRepository;
    private final TrailItemRepository trailItemRepository;
    private final ItemRepository itemRepository;
    private final ProjectVoteRepository projectVoteRepository;
    private final ProjectBookmarkRepository projectBookmarkRepository;
    private final ProjectViewRepository projectViewRepository;
    private final ItemImageReferenceRepository itemImageReferenceRepository;
    private final NotificationService notificationService;
    private final ProjectReportRepository projectReportRepository;
    private final CommentRepository commentRepository;
    private final CommentReportRepository commentReportRepository;
    private final UploadRecordRepository uploadRecordRepository;
    private final EditorImageRepository editorImageRepository;
    private final ProjectSnapshotRepository projectSnapshotRepository;
    private final TagService tagService;
    private final ImageDeletionQueue imageDeletionQueue;
    private final AccessGuard accessGuard;
    private final ProjectVersionCapture history;
    private final ProjectThumbnailResolver thumbnailResolver;
    private final ProjectResponseMapper responseMapper;
    private final ProjectPublishService publishService;
    private final R2Client r2Client;
    private final SubscriptionService subscriptions;
    private final ProjectMemberRepository memberRepository;

    public ProjectService(ProjectRepository projectRepository, TrailRepository trailRepository,
                           TrailItemRepository trailItemRepository, ItemRepository itemRepository,
                           ProjectVoteRepository projectVoteRepository, ProjectBookmarkRepository projectBookmarkRepository,
                           ProjectViewRepository projectViewRepository,
                           ItemImageReferenceRepository itemImageReferenceRepository, NotificationService notificationService,
                           ProjectReportRepository projectReportRepository, CommentRepository commentRepository,
                           CommentReportRepository commentReportRepository,
                           UploadRecordRepository uploadRecordRepository, EditorImageRepository editorImageRepository,
                           ProjectSnapshotRepository projectSnapshotRepository,
                           TagService tagService,
                           ImageDeletionQueue imageDeletionQueue,
                            AccessGuard accessGuard, ProjectThumbnailResolver thumbnailResolver,
                            ProjectResponseMapper responseMapper, ProjectPublishService publishService, R2Client r2Client,
                            SubscriptionService subscriptions, ProjectVersionCapture history,
                            ProjectMemberRepository memberRepository) {
        this.subscriptions = subscriptions;
        this.memberRepository = memberRepository;
        this.accessGuard = accessGuard;
        this.history = history;
        this.thumbnailResolver = thumbnailResolver;
        this.responseMapper = responseMapper;
        this.publishService = publishService;
        this.r2Client = r2Client;
        this.imageDeletionQueue = imageDeletionQueue;
        this.tagService = tagService;
        this.uploadRecordRepository = uploadRecordRepository;
        this.editorImageRepository = editorImageRepository;
        this.projectSnapshotRepository = projectSnapshotRepository;
        this.projectRepository = projectRepository;
        this.trailRepository = trailRepository;
        this.trailItemRepository = trailItemRepository;
        this.itemRepository = itemRepository;
        this.itemImageReferenceRepository = itemImageReferenceRepository;
        this.projectViewRepository = projectViewRepository;
        this.projectVoteRepository = projectVoteRepository;
        this.projectBookmarkRepository = projectBookmarkRepository;
        this.notificationService = notificationService;
        this.commentRepository = commentRepository;
        this.commentReportRepository = commentReportRepository;
        this.projectReportRepository = projectReportRepository;
    }

    @Transactional
    public ProjectResponseDTO create(ProjectRequestDTO request, User owner) {
        if (request.getTitle() == null || request.getTitle().isBlank()) {
            throw new RequestValidationException(RequestErrorCode.TITLE_REQUIRED);
        }
        if (request.getVisibility() == ProjectVisibility.PUBLISHED) {
            throw new RequestValidationException(RequestErrorCode.PROJECT_PUBLISH_AFTER_CREATE);
        }
        Project project = new Project();
        project.setTitle(request.getTitle());
        project.setDescription(request.getDescription());
        project.setGraphColors(request.getGraphColors());
        project.setNoteTheme(request.getNoteTheme());
        project.setVisibility(request.getVisibility());
        project.setOwner(owner);
        project.setCreationDate(new Date());
        project.setModifiedDate(new Date());
        tagService.applyProjectTags(project, responseMapper.normalizeTagNames(request.getTags()), owner.getId());
        Project saved = projectRepository.save(project);
        return responseMapper.toResponse(saved, responseMapper.liveTagNames(saved));
    }

    public List<ProjectResponseDTO> getAllForUser(User requester) {
        List<Project> projects = new ArrayList<>(projectRepository.findByOwnerId(requester.getId()));
        Map<Long, ProjectRole> roles = new HashMap<>();
        for (ProjectMember member : memberRepository.findSharedWith(requester.getId())) {
            projects.add(member.getProject());
            roles.put(member.getProject().getId(), member.getRole());
        }
        projects.removeIf(project -> project.getTrashedAt() != null);
        List<Long> projectIds = projects.stream().map(Project::getId).toList();
        Map<Long, Long> imageBytesByProjectId = uploadRecordRepository.sumBytesGroupedByProjectIdIn(projectIds).stream()
                .collect(Collectors.toMap(UploadRecordRepository.ProjectBytesSum::getProjectId, UploadRecordRepository.ProjectBytesSum::getBytes));
        Map<Long, Long> contentBytesByProjectId = itemRepository.sumContentBytesGroupedByProjectIdIn(projectIds).stream()
                .collect(Collectors.toMap(ItemRepository.ProjectContentBytesSum::getProjectId, ItemRepository.ProjectContentBytesSum::getBytes));
        Map<Long, List<String>> tagNamesByProjectId = responseMapper.tagNamesGroupedByProjectId(projectIds);
        Map<Long, ThumbnailResolution> thumbnailByProjectId = thumbnailResolver.resolveThumbnails(projects);
        return projects.stream()
                .map(p -> {
                    ProjectResponseDTO dto = responseMapper.toResponse(p, imageBytesByProjectId.getOrDefault(p.getId(), 0L)
                            + contentBytesByProjectId.getOrDefault(p.getId(), 0L),
                            tagNamesByProjectId.getOrDefault(p.getId(), List.of()),
                            thumbnailByProjectId.getOrDefault(p.getId(), ThumbnailResolution.EMPTY));
                    dto.setRole(roles.getOrDefault(p.getId(), ProjectRole.OWNER));
                    return dto;
                })
                .toList();
    }

    public ProjectResponseDTO getById(Long id, User requester) {
        Project project = accessGuard.getProject(id, requester, ProjectRole.VIEWER);
        ProjectResponseDTO dto = responseMapper.toResponse(project);
        dto.setRole(accessGuard.roleOf(project, requester));
        return dto;
    }

    public ProjectStorageDTO getStorage(Long id, User requester) {
        Project project = accessGuard.getProject(id, requester, ProjectRole.VIEWER);
        var usage = uploadRecordRepository.getImageUsageByProjectId(project.getId());
        long images = usage.getImageBytes();
        long text = itemRepository.sumContentBytesByProjectId(project.getId());
        return new ProjectStorageDTO(images + text, images, usage.getThumbnailBytes(), text);
    }

    @Transactional
    public ProjectResponseDTO update(Long id, ProjectRequestDTO request, User requester) {
        Project project = history.lock(id, requester);
        boolean changed = (request.getTitle() != null && !request.getTitle().isBlank() && !java.util.Objects.equals(request.getTitle(), project.getTitle()))
                || (request.getDescription() != null && !java.util.Objects.equals(request.getDescription(), project.getDescription()))
                || (request.getGraphColors() != null && !java.util.Objects.equals(request.getGraphColors(), project.getGraphColors()))
                || (request.getNoteTheme() != null && !java.util.Objects.equals(request.getNoteTheme(), project.getNoteTheme()))
                || (request.getVisibility() != null && request.getVisibility() != project.getVisibility())
                || (request.getTags() != null && !new java.util.HashSet<>(responseMapper.normalizeTagNames(request.getTags())).equals(new java.util.HashSet<>(responseMapper.liveTagNames(project))));
        if (!changed && request.getVisibility() != ProjectVisibility.PUBLISHED) return responseMapper.toResponse(project, responseMapper.liveTagNames(project));
        if (changed) history.beforeChange(project);
        ProjectVisibility previousVisibility = project.getVisibility();
        boolean touchesModifiedDate = false;
        if (request.getTitle() != null && !request.getTitle().isBlank()) {
            project.setTitle(request.getTitle());
            touchesModifiedDate = true;
        }
        if (request.getDescription() != null) {
            project.setDescription(request.getDescription());
            touchesModifiedDate = true;
        }
        if (request.getGraphColors() != null) {
            project.setGraphColors(request.getGraphColors());
            touchesModifiedDate = true;
        }
        if (request.getNoteTheme() != null) {
            project.setNoteTheme(request.getNoteTheme());
            touchesModifiedDate = true;
        }
        boolean firstPublish = false;
        Date firstPublishTimestamp = null;
        if (request.getVisibility() != null) {
            if (request.getVisibility() != previousVisibility) accessGuard.assertRole(project, requester, ProjectRole.OWNER);
            if (project.isModerationBlocked() && request.getVisibility() != ProjectVisibility.PRIVATE)
                throw new AccessDeniedException("Publishing is blocked by moderation");
            if (request.getVisibility() == ProjectVisibility.PUBLISHED
                    && (project.getDescription() == null || project.getDescription().isBlank())) {
                throw new RequestValidationException(RequestErrorCode.PROJECT_DESCRIPTION_REQUIRED);
            }
            project.setVisibility(request.getVisibility());
            if (request.getVisibility() == ProjectVisibility.PUBLISHED && project.getFirstPublishedDate() == null) {
                firstPublishTimestamp = new Date();
                project.setFirstPublishedDate(firstPublishTimestamp);
                firstPublish = true;
            }
            touchesModifiedDate = true;
        }
        if (request.getTags() != null) {
            tagService.applyProjectTags(project, responseMapper.normalizeTagNames(request.getTags()), requester.getId());
            touchesModifiedDate = true;
        }
        if (touchesModifiedDate) {
            project.setModifiedDate(new Date());
        }
        Project savedProject = projectRepository.save(project);
        ProjectResponseDTO response = responseMapper.toResponse(savedProject, responseMapper.liveTagNames(savedProject));
        if (request.getVisibility() == ProjectVisibility.PUBLISHED) {
            publishService.applyVisibilityTransition(project, previousVisibility, firstPublish, firstPublishTimestamp);
        }
        return response;
    }


    @Transactional
    public ProjectResponseDTO setThumbnail(Long id, SetThumbnailRequestDTO request, User requester) {
        Project project = history.lock(id, requester, ProjectRole.OWNER);
        ProjectThumbnailType type = ProjectThumbnailType.valueOf(request.getType());
        ProjectThumbnailType previousType = project.getThumbnailType();
        String previousImageUrl = project.getThumbnailImageUrl();

        if (project.getThumbnailType() == type && java.util.Objects.equals(project.getThumbnailImageUrl(), type == ProjectThumbnailType.DEDICATED ? request.getImageUrl() : null))
            return responseMapper.toResponse(project, responseMapper.liveTagNames(project));
        history.beforeChange(project);
        project.setThumbnailType(type);
        project.setThumbnailImageUrl(null);
        project.setThumbnailTrail(null);

        switch (type) {
            case GRAPH -> {
                if (trailRepository.countByProjectId(project.getId()) == 0) {
                    throw new RequestValidationException(RequestErrorCode.THUMBNAIL_TRAIL_REQUIRED);
                }
            }
            case PROJECT_IMAGE -> throw new RequestValidationException(RequestErrorCode.PRIVATE_THUMBNAIL_FORBIDDEN);
            case DEDICATED -> {
                if (request.getImageUrl() == null || request.getImageUrl().isBlank()) {
                    throw new RequestValidationException(RequestErrorCode.THUMBNAIL_URL_REQUIRED);
                }
                if (!(previousType == ProjectThumbnailType.DEDICATED && request.getImageUrl().equals(previousImageUrl))
                        && !r2Client.isOwnedUrl(request.getImageUrl(), "thumbnail", requester.getId())) {
                    throw new RequestValidationException(RequestErrorCode.THUMBNAIL_UPLOAD_REQUIRED);
                }
                project.setThumbnailImageUrl(request.getImageUrl());
            }
            case NONE -> {
            }
        }

        Project saved = projectRepository.save(project);
        if (previousType == ProjectThumbnailType.DEDICATED && previousImageUrl != null
                && !previousImageUrl.equals(saved.getThumbnailImageUrl())) {
            imageDeletionQueue.queue(previousImageUrl, requester.getId());
        }
        return responseMapper.toResponse(saved, responseMapper.liveTagNames(saved));
    }

    public List<ProjectImageDTO> listProjectImages(Long id, User requester) {
        Project project = accessGuard.getProject(id, requester, ProjectRole.VIEWER);
        return itemImageReferenceRepository.findByProjectIdOrderByItemIdAsc(project.getId()).stream()
                .map(ref -> new ProjectImageDTO(ref.getUrl(), String.valueOf(ref.getItem().getId()), ref.getItem().getTitle()))
                .toList();
    }



    @Transactional
    public void delete(Long id, User requester) {
        Project project = accessGuard.getOwnedProjectIncludingTrash(id, requester);
        tagService.applyProjectTags(project, List.of(), requester.getId());
        imageDeletionQueue.queue(project.getThumbnailImageUrl(), requester.getId());
        for (String url : itemImageReferenceRepository.findUrlsByProjectId(id)) {
            imageDeletionQueue.queue(url, requester.getId());
        }
        project.setThumbnailTrail(null);
        for (Trail trail : trailRepository.findByProjectId(id)) {
            List<TrailItem> memberships = trailItemRepository.findByTrailIdOrderByOrderIndexAsc(trail.getId());
            for (TrailItem membership : memberships) {
                Item item = membership.getItem();
                Long itemId = item.getId();
                trailItemRepository.delete(membership);
                if (trailItemRepository.findByItemId(itemId).isEmpty()) {
                    if (item.getProject() == null || item.getProject().getId().equals(id)) {
                        itemRepository.deleteById(itemId);
                    } else {
                        item.setUnfiled(true);
                        itemRepository.save(item);
                    }
                }
            }
            trailRepository.delete(trail);
        }
        
        for (com.tramo.backend.trail.entity.Item item : itemRepository.findByProjectId(id)) {
            List<TrailItem> remaining = trailItemRepository.findByItemId(item.getId());
            if (!remaining.isEmpty()) {
                item.setProject(remaining.get(0).getTrail().getProject());
                item.setUnfiled(false);
                itemRepository.save(item);
                continue;
            }
            trailItemRepository.deleteAll(trailItemRepository.findByItemId(item.getId()));
            itemRepository.delete(item);
        }
        projectVoteRepository.deleteByProjectId(id);
        projectBookmarkRepository.deleteByProjectId(id);
        projectViewRepository.deleteByProjectId(id);
        notificationService.deleteAllForProject(id);
        projectReportRepository.deleteByProjectId(id);
        projectSnapshotRepository.deleteByProjectId(id);
        List<Long> commentIds = commentRepository.findIdsByProjectId(id);
        if (!commentIds.isEmpty()) {
            commentReportRepository.deleteByCommentIdIn(commentIds);
        }
        commentRepository.clearParentReferencesForProject(id);
        commentRepository.deleteByProjectId(id);
        projectRepository.clearForkedFromReferences(id);
        projectRepository.delete(project);
        projectRepository.flush();
        editorImageRepository.deleteUnreferencedByProjectId(id);
    }








    
    
    

















































    
    


    
    

    

    
    



    
    
    
    





}
