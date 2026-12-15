// Copyright (C) 2026 Ezequiel Martino
// SPDX-License-Identifier: AGPL-3.0-only
package com.tramo.backend.project.entity;

import com.tramo.backend.tag.entity.Tag;
import com.tramo.backend.trail.entity.Trail;
import com.tramo.backend.user.entity.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(indexes = {
        @Index(name = "idx_project_owner_visibility", columnList = "user_id, visibility"),
        @Index(name = "idx_project_visibility", columnList = "visibility"),
        @Index(name = "idx_project_forked_from", columnList = "forked_from_id"),
        @Index(name = "idx_project_last_published_date", columnList = "last_published_date"),
})
public class Project {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    private java.util.UUID startRequestId;
    @Column(nullable = false)
    private boolean example;
    @Column(nullable = false)
    private boolean moderationBlocked;
    private String title;
    private String description;
    @Column(columnDefinition = "TEXT")
    private String graphColors;
    @Column(columnDefinition = "TEXT")
    private String noteTheme;
    private ProjectVisibility visibility;
    @Column(columnDefinition = "TEXT")
    private String thumbnailImageUrl;

    @Enumerated(EnumType.STRING)
    private ProjectThumbnailType thumbnailType;

    @ManyToOne
    @JoinColumn(name = "thumbnail_trail_id")
    private Trail thumbnailTrail;

    private Date creationDate;
    private Date modifiedDate;
    private Date lastEditedDate;
    @Column(nullable = false)
    private long restoreEpoch;
    @Column(nullable = false, insertable = false, updatable = false)
    private long structureVersion;
    @Column(nullable = false)
    private boolean historyUnavailable;
    private Date lastAutoVersionDate;
    @Transient
    private Long editor;
    
    private Date firstPublishedDate;
    private Date lastPublishedDate;
    private Date trashedAt;

    @Column(columnDefinition = "bigint default 0")
    private long viewCount;

    @Column(columnDefinition = "boolean default false")
    private boolean featured;

    @ManyToOne
    @JoinColumn(name = "user_id")
    private User owner;

    @ManyToOne
    @JoinColumn(name = "forked_from_id")
    private Project forkedFrom;

    private String forkedFromTitle;

    @OneToMany(mappedBy = "project")
    private List<Trail> trails;

    
    
    
    @ManyToMany
    @JoinTable(name = "project_tag",
            joinColumns = @JoinColumn(name = "project_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id"))
    private Set<Tag> projectTags = new HashSet<>();
}
