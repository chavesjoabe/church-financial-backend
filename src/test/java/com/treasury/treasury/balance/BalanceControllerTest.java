package com.treasury.treasury.balance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import com.treasury.treasury.balance.constants.BalanceTypes;
import com.treasury.treasury.balance.controller.BalanceController;
import com.treasury.treasury.balance.dto.ReceiptFileDto;
import com.treasury.treasury.balance.exceptions.InvalidReceiptException;
import com.treasury.treasury.balance.exceptions.ReceiptAccessDeniedException;
import com.treasury.treasury.balance.exceptions.ReceiptNotFoundException;
import com.treasury.treasury.balance.schema.Balance;
import com.treasury.treasury.balance.service.BalanceService;
import com.treasury.treasury.security.SecurityConfig;
import com.treasury.treasury.user.constants.UserRoles;
import com.treasury.treasury.utils.JwtUtil;

@WebMvcTest(controllers = BalanceController.class, properties = "app.jwt.secret=test-only-secret-with-at-least-32-bytes")
@Import({ SecurityConfig.class, JwtUtil.class })
public class BalanceControllerTest {

  private static final String OUTGOING = """
      {"type":"OUTGOING","value":10.5,"balanceDate":"2026-12-22T00:00:00.000Z","description":"d",
       "category":"OUTROS","paymentMethod":"MONEY","createdBy":"123"}""";

  @Autowired
  private MockMvc mvc;

  @Autowired
  private JwtUtil jwtUtil;

  @MockBean
  private BalanceService balanceService;

  private String token() {
    return jwtUtil.generateToken("123", UserRoles.COMMON, "Name").getToken();
  }

  @Test
  void shouldCreateBalanceWithReceipt() throws Exception {
    when(balanceService.create(any(), any(), any(), any(), any())).thenReturn(new Balance());

    mvc.perform(multipart("/api/balance/create")
        .file(new MockMultipartFile("balance", "blob", "application/json", OUTGOING.getBytes()))
        .file(new MockMultipartFile("receipt", "a.jpg", "image/jpeg", new byte[] { 1 }))
        .header("Authorization", token()))
        .andExpect(status().isCreated());

    verify(balanceService).create(
        argThat(dto -> BalanceTypes.OUTGOING.equals(dto.getType()) && dto.getValue() == 10.5f),
        argThat(file -> file.getSize() == 1),
        eq("123"), eq("COMMON"), eq("Name"));
  }

  @Test
  void shouldReturnBadRequestWhenReceiptIsMissing() throws Exception {
    when(balanceService.create(any(), isNull(), any(), any(), any())).thenThrow(new InvalidReceiptException("x"));
    when(balanceService.create(any(), any(), any(), any())).thenThrow(new InvalidReceiptException("x"));

    mvc.perform(multipart("/api/balance/create")
        .file(new MockMultipartFile("balance", "blob", "application/json", OUTGOING.getBytes()))
        .header("Authorization", token()))
        .andExpect(status().isBadRequest());

    mvc.perform(post("/api/balance/create")
        .contentType(MediaType.APPLICATION_JSON).content(OUTGOING)
        .header("Authorization", token()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void shouldReturnReceipt() throws Exception {
    when(balanceService.getReceipt("1", "123", "COMMON"))
        .thenReturn(new ReceiptFileDto(new ByteArrayResource(new byte[] { 1, 2 }), MediaType.IMAGE_PNG));
    when(balanceService.getReceipt("2", "123", "COMMON")).thenThrow(new ReceiptAccessDeniedException());
    when(balanceService.getReceipt("3", "123", "COMMON")).thenThrow(new ReceiptNotFoundException());

    mvc.perform(get("/api/balance/1/receipt").header("Authorization", token()))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.IMAGE_PNG))
        .andExpect(content().bytes(new byte[] { 1, 2 }))
        .andExpect(header().string("Cache-Control", "no-cache, private"));
    mvc.perform(get("/api/balance/2/receipt").header("Authorization", token())).andExpect(status().isForbidden());
    mvc.perform(get("/api/balance/3/receipt").header("Authorization", token())).andExpect(status().isNotFound());
  }

  @Test
  void shouldRejectInvalidOrMissingToken() throws Exception {
    String foreignToken = new JwtUtil("another-test-secret-with-at-least-32-bytes")
        .generateToken("123", UserRoles.ADMIN, "Name").getToken();

    // the browser can only read the 401 when the CORS header is present
    mvc.perform(get("/api/balance/1/receipt")
        .header("Origin", "https://app.example")
        .header("Authorization", foreignToken))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("Access-Control-Allow-Origin", "*"));
    mvc.perform(get("/api/balance/1/receipt")).andExpect(status().isForbidden());

    verifyNoInteractions(balanceService);
  }
}
