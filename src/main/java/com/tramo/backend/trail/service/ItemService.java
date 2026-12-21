// Copyright (C) 2026 Ezequiel Martino
// SPDX-License-Identifier: AGPL-3.0-only
package com.tramo.backend.trail.service;

import com.tramo.backend.collab.repository.ItemYdocRepository;
import com.tramo.backend.exception.CollabActiveException;
import com.tramo.backend.project.service.ProjectVersionCapture;
import com.tramo.backend.exception.RequestErrorCode;
import com.tramo.backend.exception.RequestValidationException;
import com.tramo.backend.trail.dto.ItemTextStatsDTO;
import com.tramo.backend.trail.dto.ProjectTextStatsDTO;
import com.tramo.backend.exception.ResourceNotFoundException;
import com.tramo.backend.trail.dto.ItemContentResponseDTO;
import com.tramo.backend.trail.dto.ItemRequestDTO;
import com.tramo.backend.trail.dto.ItemResponseDTO;
import com.tramo.backend.trail.dto.MapItemPreviewDTO;
import com.tramo.backend.trail.dto.TrailItemContentDTO;
import com.tramo.backend.trail.dto.TrailItemDTO;
import com.tramo.backend.trail.entity.Item;
import com.tramo.backend.trail.entity.ItemContent;
import com.tramo.backend.trail.entity.ItemImageReference;
import com.tramo.backend.trail.entity.Trail;
import com.tramo.backend.trail.entity.TrailItem;
import com.tramo.backend.trail.repository.ItemImageReferenceRepository;
import com.tramo.backend.trail.repository.ItemRepository;
import com.tramo.backend.trail.repository.TrailItemRepository;
import com.tramo.backend.trail.repository.TrailRepository;
import com.tramo.backend.project.entity.Project;
import com.tramo.backend.project.entity.ProjectRole;
import com.tramo.backend.project.service.AccessGuard;
import com.tramo.backend.upload.ImageDeletionQueue;
import com.tramo.backend.common.ContentLimits;
import com.tramo.backend.common.LexicalContent;
import com.tramo.backend.subscription.service.SubscriptionService;
import com.tramo.backend.upload.R2Client;
import com.tramo.backend.upload.service.EditorImageService;
import com.tramo.backend.upload.entity.PendingImageDeletion;
import com.tramo.backend.upload.repository.PendingImageDeletionRepository;
import com.tramo.backend.user.entity.User;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.security.access.AccessDeniedException;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ItemService {
    private static final Logger log = LoggerFactory.getLogger(ItemService.class);
    private static final long IMAGE_DELETION_GRACE_MS = 24 * 60 * 60 * 1000L;
    private static final long IMAGE_DELETION_PURGE_INTERVAL_MS = 60 * 60 * 1000L;
    private static final int MIN_SEARCH_LENGTH = 3;

    private final ItemRepository itemRepository;
    private final TrailItemRepository trailItemRepository;
    private final TrailService trailService;
    private final TrailRepository trailRepository;
    private final AccessGuard accessGuard;
    private final R2Client r2Client;
    private final PendingImageDeletionRepository pendingImageDeletionRepository;
    private final ItemImageReferenceRepository itemImageReferenceRepository;
    private final ImageDeletionQueue imageDeletionQueue;
    private final ObjectMapper objectMapper;
    private final EditorImageService editorImages;
    private final SubscriptionService subscriptions;
    private final ProjectVersionCapture history;
    private final ItemYdocRepository ydocs;

    public ItemService(ItemRepository itemRepository, TrailItemRepository trailItemRepository,
                        TrailService trailService,
                        TrailRepository trailRepository, AccessGuard accessGuard,
                        R2Client r2Client, PendingImageDeletionRepository pendingImageDeletionRepository,
                        ItemImageReferenceRepository itemImageReferenceRepository,
                        ImageDeletionQueue imageDeletionQueue, ObjectMapper objectMapper, EditorImageService editorImages,
                        SubscriptionService subscriptions, ProjectVersionCapture history, ItemYdocRepository ydocs) {
        this.itemRepository = itemRepository;
        this.trailItemRepository = trailItemRepository;
        this.trailService = trailService;
        this.trailRepository = trailRepository;
        this.accessGuard = accessGuard;
        this.r2Client = r2Client;
        this.pendingImageDeletionRepository = pendingImageDeletionRepository;
        this.itemImageReferenceRepository = itemImageReferenceRepository;
        this.imageDeletionQueue = imageDeletionQueue;
        this.objectMapper = objectMapper;
        this.editorImages = editorImages;
        this.subscriptions = subscriptions;
        this.history = history;
        this.ydocs = ydocs;
    }

    @Transactional
    public ItemResponseDTO create(Long trailId, ItemRequestDTO request, User requester) {
        if (request.getTitle() == null || request.getTitle().isBlank()) {
            throw new RequestValidationException(RequestErrorCode.TITLE_REQUIRED);
        }
        Trail trail = trailService.getOwnedTrailForUpdate(trailId, requester);
        history.beforeStructureChange(trail.getProject());

        ItemContent content = new ItemContent();
        content.setContent("");
        content.setUpdatedDate(new Date());

        Item item = new Item();
        item.setTitle(request.getTitle());
        item.setType(request.getType());
        item.setTitleAlign("center");
        item.setContent(content);
        item.setProject(trail.getProject());
        item.setCreatedDate(new Date());
        item.setModifiedDate(new Date());
        item = itemRepository.save(item);

        TrailItem trailItem = new TrailItem();
        trailItem.setTrail(trail);
        trailItem.setItem(item);
        trailItem.setOrderIndex(trailItemRepository.countByTrailId(trailId));
        trailItemRepository.save(trailItem);

        return toResponse(item);
    }

    
    @Transactional
    public ItemResponseDTO createLoose(Long projectId, ItemRequestDTO request, User requester) {
        if (request.getTitle() == null || request.getTitle().isBlank()) {
            throw new RequestValidationException(RequestErrorCode.TITLE_REQUIRED);
        }
        Project project = history.lock(projectId, requester);
        history.beforeStructureChange(project);

        ItemContent content = new ItemContent();
        content.setContent("");
        content.setUpdatedDate(new Date());

        Item item = new Item();
        item.setTitle(request.getTitle());
        item.setType(request.getType());
        item.setTitleAlign("center");
        item.setContent(content);
        item.setProject(project);
        item.setUnfiled(true);
        item.setCreatedDate(new Date());
        item.setModifiedDate(new Date());
        return toResponse(itemRepository.save(item));
    }

    public List<ItemResponseDTO> getItemsForProject(Long projectId, User requester) {
        accessGuard.getProject(projectId, requester, ProjectRole.VIEWER);
        return itemRepository.findByProjectId(projectId).stream()
                .map(this::toResponse)
                .toList();
    }

    public Map<String, MapItemPreviewDTO> getMapPreviews(Long projectId, boolean withText, User requester) {
        accessGuard.getProject(projectId, requester, ProjectRole.VIEWER);
        List<Item> items = itemRepository.findForExport(projectId);
        Set<Long> itemIds = items.stream().map(Item::getId).collect(Collectors.toSet());
        Map<String, MapItemPreviewDTO> previews = new LinkedHashMap<>();
        for (Item item : items) {
            String content = item.getContent() == null ? null : item.getContent().getContent();
            previews.put(String.valueOf(item.getId()), mapPreview(content, itemIds, withText));
        }
        return previews;
    }

    private MapItemPreviewDTO mapPreview(String content, Set<Long> itemIds, boolean withText) {
        if (content == null || content.isBlank()) return new MapItemPreviewDTO(withText ? "" : null, List.of());
        try {
            JsonNode root = objectMapper.readTree(content).path("root");
            StringBuilder preview = new StringBuilder();
            JsonNode blocks = root.path("children");
            if (withText && blocks.isArray()) {
                for (JsonNode block : blocks) {
                    StringBuilder text = new StringBuilder();
                    appendPlainText(block, text);
                    String trimmed = text.toString().trim();
                    if (trimmed.isEmpty()) continue;
                    if (!preview.isEmpty()) preview.append("\n\n");
                    preview.append(trimmed);
                    if (preview.length() > 256) {
                        preview.setLength(256);
                        preview = new StringBuilder(preview.toString().stripTrailing()).append("...");
                        break;
                    }
                }
            }
            Set<String> linkedIds = new LinkedHashSet<>();
            collectMapLinks(root, itemIds, linkedIds);
            return new MapItemPreviewDTO(withText ? preview.toString() : null, List.copyOf(linkedIds));
        } catch (Exception ignored) {
            return new MapItemPreviewDTO(withText ? "" : null, List.of());
        }
    }

    private void collectMapLinks(JsonNode node, Set<Long> itemIds, Set<String> linkedIds) {
        if ("link".equals(node.path("type").asText(""))) {
            String rel = node.path("rel").asText("");
            if (rel.startsWith("tramo-idea:") || rel.startsWith("mypath-idea:")) {
                try {
                    Long id = Long.parseLong(rel.substring(rel.indexOf(':') + 1));
                    if (itemIds.contains(id)) linkedIds.add(String.valueOf(id));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        for (JsonNode child : node.path("children")) collectMapLinks(child, itemIds, linkedIds);
    }

    public List<Long> searchItemIds(Long projectId, String q, User requester) {
        accessGuard.getProject(projectId, requester, ProjectRole.VIEWER);
        String needle = q == null ? "" : q.trim().toLowerCase();
        if (needle.length() < MIN_SEARCH_LENGTH) {
            return List.of();
        }
        return itemRepository.findByProjectId(projectId).stream()
                .filter(item -> plainTextForSearch(item.getContent()).contains(needle))
                .map(Item::getId)
                .toList();
    }

    public ProjectTextStatsDTO getProjectTextStats(Long projectId, User requester) {
        accessGuard.getProject(projectId, requester, ProjectRole.VIEWER);
        var items = itemRepository.findTextStatsByProjectId(projectId);
        return new ProjectTextStatsDTO(
                items.stream().mapToLong(ItemTextStatsDTO::words).sum(),
                items.stream().mapToLong(ItemTextStatsDTO::characters).sum(), items);
    }

    private String plainTextForSearch(ItemContent content) {
        if (content == null || content.getContent() == null || content.getContent().isBlank()) {
            return "";
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(content.getContent());
        } catch (Exception e) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        appendPlainText(root.has("root") ? root.get("root") : root, text);
        return text.toString().toLowerCase();
    }

    private void appendPlainText(JsonNode node, StringBuilder out) {
        String text = node.path("text").asText(null);
        if (text != null) {
            out.append(text);
        } else {
            String equation = node.path("equation").asText(null);
            if (equation != null) {
                out.append(equation);
            }
        }
        JsonNode children = node.path("children");
        if (children.isArray()) {
            for (JsonNode child : children) {
                appendPlainText(child, out);
            }
        }
    }

    public List<TrailItemDTO> getAllForTrail(Long trailId, User requester) {
        trailService.getOwnedTrail(trailId, requester, ProjectRole.VIEWER);
        return trailItemRepository.findByTrailIdOrderByOrderIndexAsc(trailId).stream()
                .map(this::toStepResponse)
                .toList();
    }

    @Transactional
    public void reorderTrailItems(Long trailId, List<Long> itemIds, User requester) {
        Trail trail = trailService.getOwnedTrailForUpdate(trailId, requester);
        List<TrailItem> steps = trailItemRepository.findByTrailIdOrderByOrderIndexAsc(trailId);
        Map<Long, TrailItem> byItemId = steps.stream()
                .collect(Collectors.toMap(step -> step.getItem().getId(), step -> step));
        if (itemIds.size() != byItemId.size() || !byItemId.keySet().equals(new HashSet<>(itemIds))) {
            throw new RequestValidationException(RequestErrorCode.TRAIL_ORDER_INVALID);
        }
        if (steps.stream().map(step -> step.getItem().getId()).toList().equals(itemIds)) return;
        history.beforeStructureChange(trail.getProject());
        for (int index = 0; index < itemIds.size(); index++) {
            byItemId.get(itemIds.get(index)).setOrderIndex(index);
        }
        trailItemRepository.saveAll(steps);
    }

    public List<TrailItemContentDTO> getContentsForTrail(Long trailId, User requester) {
        trailService.getOwnedTrail(trailId, requester, ProjectRole.VIEWER);
        return trailItemRepository.findByTrailIdOrderByOrderIndexAsc(trailId).stream()
                .map(step -> {
                    Item item = step.getItem();
                    ItemContent content = item.getContent();
                    return new TrailItemContentDTO(item.getId(), content != null ? content.getContent() : "", content != null ? content.getExtractionEpoch() : 0);
                })
                .toList();
    }

    private TrailItemDTO toStepResponse(TrailItem step) {
        Item item = step.getItem();
        return new TrailItemDTO(
                item.getId(),
                item.getTitle(),
                item.getType(),
                item.getTitleAlign(),
                item.getCreatedDate(),
                item.getModifiedDate()
        );
    }

    
    @Transactional
    public ItemResponseDTO update(Long id, ItemRequestDTO request, User requester) {
        List<Long> affected = history.itemProjects(id);
        Project project = history.lockItem(id, requester, affected);
        Item item = getOwnedItem(id, requester, ProjectRole.EDITOR);
        boolean changed = (request.getTitle() != null && !request.getTitle().isBlank() && !Objects.equals(request.getTitle(), item.getTitle()))
                || (request.getType() != null && !Objects.equals(request.getType(), item.getType()))
                || (request.getTitleAlign() != null && !Objects.equals(request.getTitleAlign(), item.getTitleAlign()));
        if (!changed) return toResponse(item);
        history.beforeStructureChange(project, affected);
        if (request.getTitle() != null && !request.getTitle().isBlank()) {
            item.setTitle(request.getTitle());
        }
        if (request.getType() != null) {
            item.setType(request.getType());
        }
        if (request.getTitleAlign() != null) {
            item.setTitleAlign(request.getTitleAlign());
        }
        item.setModifiedDate(new Date());
        return toResponse(itemRepository.save(item));
    }

    @Transactional
    public void delete(Long id, User requester) {
        List<Long> affected = history.itemProjects(id);
        Project project = history.lockItem(id, requester, affected);
        Item item = getOwnedItem(id, requester, ProjectRole.EDITOR);
        history.beforeStructureChange(project, affected);
        deleteItemCompletely(item, project.getOwner().getId());
    }

    private void deleteItemCompletely(Item item, Long ownerId) {
        trailItemRepository.deleteAll(trailItemRepository.findByItemId(item.getId()));
        imageDeletionQueue.queueItemImages(item.getId(), ownerId);
        itemImageReferenceRepository.deleteByItemId(item.getId());
        itemRepository.delete(item);
    }

    @Transactional
    public ItemContentResponseDTO getContent(Long id, User requester) {
        Item item = getOwnedItem(id, requester, ProjectRole.VIEWER);
        String content = item.getContent() != null ? item.getContent().getContent() : "";
        return new ItemContentResponseDTO(content, item.getContent() == null ? 0 : item.getContent().getExtractionEpoch());
    }

    @Transactional
    public void updateContent(Long id, String content, User requester) {
        updateContent(id, content, null, null, requester);
    }

    @Transactional
    public void updateContent(Long id, String content, Integer extractionEpoch, User requester) {
        updateContent(id, content, extractionEpoch, null, requester);
    }

    @Transactional
    public void updateContent(Long id, String content, Integer extractionEpoch, String expectedContent, User requester) {
        ContentLimits.assertNote(content);
        Project project = history.lockItem(id, requester);
        itemRepository.lockById(id).orElseThrow(() -> new ResourceNotFoundException("Item not found"));
        Item item = getOwnedItem(id, requester, ProjectRole.EDITOR);
        if (ydocs.existsById(id)) throw new CollabActiveException();
        ItemContent itemContent = item.getContent();
        int epoch = itemContent == null ? 0 : itemContent.getExtractionEpoch();
        if ((extractionEpoch == null && epoch != 0) || (extractionEpoch != null && extractionEpoch != epoch))
            throw new com.tramo.backend.exception.ExtractionConflictException("This note was restored or extracted in another session. Your changes were kept locally; reload the note before saving.");
        applyContent(item, project, content, expectedContent);
    }

    public void applyContent(Item item, Project project, String content, String expectedContent) {
        ItemContent itemContent = item.getContent();
        String previousContent = itemContent != null ? itemContent.getContent() : null;
        LexicalContent.validateUpdate(content, previousContent);
        content = LexicalContent.sanitizeLinks(content);
        long growth = (long) ContentLimits.bytes(content) - ContentLimits.bytes(previousContent);
        if (growth > 0) subscriptions.assertUploadAllowed(project.getOwner(), growth, subscriptions.isSupporter(project.getOwner()));
        if (expectedContent != null && !Objects.equals(expectedContent, previousContent == null ? "" : previousContent))
            throw new com.tramo.backend.exception.ExtractionConflictException("This note changed in another session. Your changes were kept locally; reload before saving.");
        if (Objects.equals(content, previousContent)) return;
        history.beforeChange(project, item.getId());
        if (itemContent == null) {
            itemContent = new ItemContent();
            item.setContent(itemContent);
        }
        itemContent.setContent(content);
        itemContent.setUpdatedDate(new Date());
        itemRepository.save(item);
        editorImages.syncItem(item, content);
        Set<String> newUrls = r2Client.extractReferencedUrls(content);
        resyncImageReferences(item, newUrls);
        for (String url : r2Client.extractReferencedUrls(previousContent)) {
            if (!newUrls.contains(url)) imageDeletionQueue.queue(url, project.getOwner().getId());
        }
    }

    
    
    private void resyncImageReferences(Item item, Set<String> newUrls) {
        Set<String> existing = Set.copyOf(itemImageReferenceRepository.findUrlsByItemId(item.getId()));
        if (existing.equals(newUrls)) return;

        Set<String> stale = existing.stream().filter(url -> !newUrls.contains(url)).collect(Collectors.toSet());
        if (!stale.isEmpty()) {
            itemImageReferenceRepository.deleteByItemIdAndUrlIn(item.getId(), stale);
        }
        for (String url : newUrls) {
            if (existing.contains(url)) continue;
            ItemImageReference reference = new ItemImageReference();
            reference.setItem(item);
            reference.setUrl(url);
            itemImageReferenceRepository.save(reference);
        }
    }

    @Scheduled(fixedRate = IMAGE_DELETION_PURGE_INTERVAL_MS)
    public void purgePendingImageDeletions() {
        Date cutoff = new Date(System.currentTimeMillis() - IMAGE_DELETION_GRACE_MS);
        for (PendingImageDeletion pending : pendingImageDeletionRepository.findByRequestedAtBefore(cutoff)) {
            if (!r2Client.isOwnedPublicUrl(pending.getUrl(), pending.getOwnerId())) {
                pendingImageDeletionRepository.delete(pending);
                continue;
            }
            if (pendingImageDeletionRepository.isReferencedGlobally(pending.getUrl())) continue;
            log.info("event=pending_image_deletion_started");
            if (r2Client.deleteByPublicUrl(pending.getUrl(), pending.getOwnerId())) {
                pendingImageDeletionRepository.delete(pending);
            }
        }
    }

    @Transactional
    public void attachToTrail(Long trailId, Long itemId, User requester) {
        Trail trail = trailService.getOwnedTrailForUpdate(trailId, requester);
        Item item = getOwnedItem(itemId, requester, ProjectRole.EDITOR);
        if (item.getProject() == null || !item.getProject().getId().equals(trail.getProject().getId())) {
            throw new RequestValidationException(RequestErrorCode.PROJECT_ITEM_INVALID);
        }
        if (trailItemRepository.existsByTrailIdAndItemId(trail.getId(), item.getId())) {
            return;
        }
        history.beforeStructureChange(trail.getProject());
        TrailItem trailItem = new TrailItem();
        trailItem.setTrail(trail);
        trailItem.setItem(item);
        trailItem.setOrderIndex(trailItemRepository.countByTrailId(trailId));
        trailItemRepository.save(trailItem);
    }

    @Transactional
    public void detachFromTrail(Long trailId, Long itemId, User requester) {
        Trail trail = trailService.getOwnedTrailForUpdate(trailId, requester);
        Item item = getOwnedItem(itemId, requester, ProjectRole.EDITOR);

        var membership = trailItemRepository.findByTrailIdAndItemId(trailId, item.getId());
        if (membership.isEmpty()) return;
        history.beforeStructureChange(trail.getProject());
        trailItemRepository.delete(membership.get());

        
        
        
        if (trailItemRepository.findByItemId(item.getId()).isEmpty()) {
            if (item.getProject() == null) {
                deleteItemCompletely(item, trail.getProject().getOwner().getId());
            } else {
                item.setUnfiled(true);
                itemRepository.save(item);
            }
        }
    }

    
    private Item getOwnedItem(Long id, User requester, ProjectRole min) {
        Item item = itemRepository.findByIdWithProject(id)
                .orElseThrow(() -> new ResourceNotFoundException("Item not found"));
        if (!roleOf(item, requester).atLeast(min)) {
            throw new AccessDeniedException("Insufficient project role");
        }
        return item;
    }

    public ProjectRole roleOf(Long id, User requester) {
        return roleOf(itemRepository.findByIdWithProject(id)
                .orElseThrow(() -> new ResourceNotFoundException("Item not found")), requester);
    }

    private ProjectRole roleOf(Item item, User requester) {
        List<Project> projects = item.getProject() != null
                ? List.of(item.getProject())
                : trailItemRepository.findByItemId(item.getId()).stream().map(pi -> pi.getTrail().getProject()).toList();
        return projects.stream().map(p -> accessGuard.roleOf(p, requester)).filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElseThrow(() -> new ResourceNotFoundException("Item not found"));
    }

    private ItemResponseDTO toResponse(Item item) {
        return new ItemResponseDTO(
                item.getId(),
                item.getTitle(),
                item.getType(),
                item.getTitleAlign(),
                item.getCreatedDate(),
                item.getModifiedDate(),
                Boolean.TRUE.equals(item.getUnfiled())
        );
    }
}
