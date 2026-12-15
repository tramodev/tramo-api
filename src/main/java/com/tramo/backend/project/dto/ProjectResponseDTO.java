// Copyright (C) 2026 Ezequiel Martino
// SPDX-License-Identifier: AGPL-3.0-only
package com.tramo.backend.project.dto;

import com.tramo.backend.project.entity.ProjectRole;
import com.tramo.backend.project.entity.ProjectVisibility;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

import java.util.Date;
import java.util.List;

@Getter
@Setter
@AllArgsConstructor
public class ProjectResponseDTO {
    private String id;
    private long restoreEpoch;
    private String title;
    private String description;
    private String graphColors;
    private String noteTheme;
    private ProjectVisibility visibility;
    private String thumbnailImageUrl;
    private GraphPreviewDTO thumbnailGraph;
    private List<String> tags;
    private Date creationDate;
    private Date modifiedDate;
    private long storageBytes;
    private String forkedFromProjectId;
    private String forkedFromTitle;
    private String forkedFromOwnerUsername;
    private String ownerUsername;
    private ProjectRole role;
    private Date trashedAt;
}
