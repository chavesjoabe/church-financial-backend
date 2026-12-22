package com.treasury.treasury.security;

import java.io.IOException;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.treasury.treasury.utils.JwtUtil;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class JwtFilter extends OncePerRequestFilter {

  private final JwtUtil jwtUtil;

  public JwtFilter(JwtUtil jwtUtil) {
    this.jwtUtil = jwtUtil;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {

      if(request.getHeader("Authorization") != null) {
        try {
          UsernamePasswordAuthenticationToken auth = jwtUtil.decodeToken(request);
          SecurityContextHolder.getContext().setAuthentication(auth);
        } catch (JwtException | IllegalArgumentException exception) {
          // invalid or expired token
          response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
          return;
        }
      }

    // jogando o request para frente
    filterChain.doFilter(request, response);
  }
}
