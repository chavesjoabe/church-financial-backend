package com.treasury.treasury.balance.exceptions;

public class ReceiptNotFoundException extends RuntimeException {
  public ReceiptNotFoundException() {
    super("RECEIPT NOT FOUND");
  }
}
