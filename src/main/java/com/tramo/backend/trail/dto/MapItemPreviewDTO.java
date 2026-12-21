package com.tramo.backend.trail.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record MapItemPreviewDTO(String text, List<String> linkedItemIds) {
}
