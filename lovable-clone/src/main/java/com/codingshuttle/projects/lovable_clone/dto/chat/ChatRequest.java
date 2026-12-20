package com.codingshuttle.projects.lovable_clone.dto.chat;

import com.codingshuttle.projects.lovable_clone.service.AiGenerationService;

public record ChatRequest(String message, Long projectId)
{
}
