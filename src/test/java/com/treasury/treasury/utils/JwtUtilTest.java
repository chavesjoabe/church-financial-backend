package com.treasury.treasury.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Date;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import com.treasury.treasury.user.constants.UserRoles;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SignatureException;
import io.jsonwebtoken.security.WeakKeyException;

public class JwtUtilTest {

  private final JwtUtil jwtUtil = new JwtUtil("test-only-secret-with-at-least-32-bytes");

  private MockHttpServletRequest requestWith(String token) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("Authorization", token);
    return request;
  }

  @Test
  void shouldDecodeItsOwnToken() {
    MockHttpServletRequest request = requestWith(jwtUtil.generateToken("123", UserRoles.ADMIN, "Name").getToken());

    assertEquals("123", jwtUtil.decodeToken(request).getPrincipal());
    assertEquals("ADMIN", request.getAttribute("loggedUserRole"));
  }

  @Test
  void shouldRejectTokenSignedWithAnotherKey() {
    JwtUtil other = new JwtUtil("another-test-secret-with-at-least-32-bytes");
    String token = other.generateToken("123", UserRoles.ADMIN, "Name").getToken();

    assertThrows(SignatureException.class, () -> jwtUtil.decodeToken(requestWith(token)));
  }

  @Test
  void shouldRejectExpiredToken() {
    String token = Jwts.builder()
        .setSubject("123")
        .setExpiration(new Date(System.currentTimeMillis() - 1000))
        .signWith(jwtUtil.getSignKey())
        .compact();

    assertThrows(ExpiredJwtException.class, () -> jwtUtil.decodeToken(requestWith(token)));
  }

  @Test
  void shouldRejectShortKey() {
    assertThrows(WeakKeyException.class, () -> new JwtUtil("short"));
  }
}
