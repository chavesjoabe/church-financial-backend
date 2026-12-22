package com.treasury.treasury.balance.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.treasury.treasury.balance.dto.ReceiptFileDto;
import com.treasury.treasury.balance.exceptions.InvalidReceiptException;
import com.treasury.treasury.balance.exceptions.ReceiptNotFoundException;

@Service
public class ReceiptStorageService {

  private final Path directory;

  public ReceiptStorageService(@Value("${app.receipts.dir}") String directory) {
    this.directory = Path.of(directory).toAbsolutePath().normalize();
  }

  public String store(String balanceId, MultipartFile file) {
    try {
      byte[] content = file.getBytes();
      String fileName = balanceId + "." + detectExtension(content);
      Path target = resolve(fileName);

      Files.createDirectories(directory);
      try {
        Files.write(target, content);
      } catch (IOException exception) {
        Files.deleteIfExists(target);
        throw exception;
      }

      return fileName;
    } catch (IOException exception) {
      throw new UncheckedIOException("ERROR ON STORE RECEIPT", exception);
    }
  }

  public ReceiptFileDto load(String fileName) {
    Path file = resolve(fileName);

    if (!Files.isRegularFile(file)) {
      throw new ReceiptNotFoundException();
    }

    return new ReceiptFileDto(new FileSystemResource(file), contentTypeOf(fileName));
  }

  public void delete(String fileName) {
    try {
      Files.deleteIfExists(resolve(fileName));
    } catch (IOException exception) {
      throw new UncheckedIOException("ERROR ON DELETE RECEIPT", exception);
    }
  }

  private Path resolve(String fileName) {
    Path file = directory.resolve(fileName).normalize();

    if (!directory.equals(file.getParent())) {
      throw new ReceiptNotFoundException();
    }

    return file;
  }

  // The client can send any name or content type, so the type comes from the file signature.
  private String detectExtension(byte[] content) {
    if (startsWith(content, 0, new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF })) {
      return "jpg";
    }

    if (startsWith(content, 0, new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' })) {
      return "png";
    }

    if (startsWith(content, 0, "RIFF".getBytes(StandardCharsets.US_ASCII))
        && startsWith(content, 8, "WEBP".getBytes(StandardCharsets.US_ASCII))) {
      return "webp";
    }

    throw new InvalidReceiptException("RECEIPT MUST BE A JPEG, PNG OR WEBP IMAGE");
  }

  private boolean startsWith(byte[] content, int offset, byte[] signature) {
    if (content.length < offset + signature.length) {
      return false;
    }

    for (int i = 0; i < signature.length; i++) {
      if (content[offset + i] != signature[i]) {
        return false;
      }
    }

    return true;
  }

  private MediaType contentTypeOf(String fileName) {
    if (fileName.endsWith(".png")) {
      return MediaType.IMAGE_PNG;
    }

    if (fileName.endsWith(".webp")) {
      return MediaType.valueOf("image/webp");
    }

    return MediaType.IMAGE_JPEG;
  }
}
