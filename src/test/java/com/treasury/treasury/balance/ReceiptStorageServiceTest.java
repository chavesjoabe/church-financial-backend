package com.treasury.treasury.balance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import com.treasury.treasury.balance.dto.ReceiptFileDto;
import com.treasury.treasury.balance.exceptions.InvalidReceiptException;
import com.treasury.treasury.balance.exceptions.ReceiptNotFoundException;
import com.treasury.treasury.balance.service.ReceiptStorageService;

public class ReceiptStorageServiceTest {

  private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1 };
  private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1 };
  private static final byte[] WEBP = "RIFF1234WEBP".getBytes(StandardCharsets.US_ASCII);

  @TempDir
  private Path root;
  private Path directory;
  private ReceiptStorageService storage;

  @BeforeEach
  void setUp() {
    directory = root.resolve("receipts");
    storage = new ReceiptStorageService(directory.toString());
  }

  private MockMultipartFile file(byte[] content) {
    return new MockMultipartFile("receipt", "../../evil.html", "text/html", content);
  }

  private void assertStored(byte[] content, String extension, String contentType) throws Exception {
    String fileName = storage.store("id", file(content));
    ReceiptFileDto receipt = storage.load(fileName);

    assertEquals("id." + extension, fileName);
    assertEquals(contentType, receipt.contentType().toString());
    assertArrayEquals(content, receipt.resource().getContentAsByteArray());
  }

  @Test
  void shouldStoreSupportedImagesUsingTheirContent() throws Exception {
    assertStored(JPEG, "jpg", "image/jpeg");
    assertStored(PNG, "png", "image/png");
    assertStored(WEBP, "webp", "image/webp");
  }

  @Test
  void shouldRejectFilesThatAreNotImages() {
    MockMultipartFile fake = new MockMultipartFile("receipt", "a.jpg", "image/jpeg", "<html>".getBytes());

    assertThrows(InvalidReceiptException.class, () -> storage.store("id", fake));
    assertThrows(InvalidReceiptException.class, () -> storage.store("id", file(new byte[0])));
    assertFalse(Files.exists(directory));
  }

  @Test
  void shouldNotReadOutsideTheDirectory() throws Exception {
    Files.write(root.resolve("secret.jpg"), JPEG);

    assertThrows(ReceiptNotFoundException.class, () -> storage.load("../secret.jpg"));
  }

  @Test
  void shouldDeleteReceipt() {
    String fileName = storage.store("id", file(JPEG));
    storage.delete(fileName);

    assertThrows(ReceiptNotFoundException.class, () -> storage.load(fileName));
  }
}
