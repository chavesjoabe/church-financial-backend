package com.treasury.treasury.balance.exceptions;

public class ReceiptAccessDeniedException extends RuntimeException {
  public ReceiptAccessDeniedException() {
    super("USER CANNOT ACCESS THIS RECEIPT");
  }
}
