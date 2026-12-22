package com.treasury.treasury.balance.dto;

import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;

public record ReceiptFileDto(Resource resource, MediaType contentType) {
}
