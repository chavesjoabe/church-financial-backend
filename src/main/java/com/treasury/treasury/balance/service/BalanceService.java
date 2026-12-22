package com.treasury.treasury.balance.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import com.treasury.treasury.balance.constants.BalanceIncomingTypes;
import com.treasury.treasury.balance.constants.BalanceStatus;
import com.treasury.treasury.balance.constants.BalanceTypes;
import com.treasury.treasury.balance.constants.PaymentMethods;
import com.treasury.treasury.balance.dto.AccountingReportItemDto;
import com.treasury.treasury.balance.dto.AccountingReportItemV2Dto;
import com.treasury.treasury.balance.dto.BalanceDto;
import com.treasury.treasury.balance.dto.DashboardDataDto;
import com.treasury.treasury.balance.dto.ReceiptFileDto;
import com.treasury.treasury.balance.dto.UpdateBalanceDto;
import com.treasury.treasury.balance.exceptions.InvalidReceiptException;
import com.treasury.treasury.balance.exceptions.OfxCreationException;
import com.treasury.treasury.balance.exceptions.ReceiptAccessDeniedException;
import com.treasury.treasury.balance.exceptions.ReceiptNotFoundException;
import com.treasury.treasury.balance.repository.BalanceRepository;
import com.treasury.treasury.balance.schema.Balance;
import com.treasury.treasury.commons.loggerService.LoggerService;
import com.treasury.treasury.tax.schema.Tax;
import com.treasury.treasury.tax.service.TaxService;
import com.treasury.treasury.user.constants.UserRoles;
import com.webcohesion.ofx4j.domain.data.ResponseEnvelope;
import com.webcohesion.ofx4j.domain.data.banking.BankStatementResponseTransaction;
import com.webcohesion.ofx4j.domain.data.common.Transaction;
import com.webcohesion.ofx4j.io.AggregateUnmarshaller;

@Service
public class BalanceService {

  private final BalanceRepository balanceRepository;
  private final TaxService taxService;
  private final LoggerService logger;
  private final ReceiptStorageService receiptStorageService;

  public BalanceService(
      BalanceRepository balanceRepository,
      TaxService taxService,
      LoggerService logger,
      ReceiptStorageService receiptStorageService) {

    this.balanceRepository = balanceRepository;
    this.taxService = taxService;
    this.logger = logger;
    this.receiptStorageService = receiptStorageService;
  }

  public Balance create(
      BalanceDto balanceDto,
      String loggedUserDocument,
      String loggedUserRole,
      String loggedUserName) {
    return this.create(balanceDto, null, loggedUserDocument, loggedUserRole, loggedUserName);
  }

  public Balance create(
      BalanceDto balanceDto,
      MultipartFile receipt,
      String loggedUserDocument,
      String loggedUserRole,
      String loggedUserName) {

    boolean isOutgoing = BalanceTypes.OUTGOING.equals(balanceDto.getType());

    if (isOutgoing && (receipt == null || receipt.isEmpty())) {
      throw new InvalidReceiptException("RECEIPT IS REQUIRED FOR OUTGOING BALANCES");
    }

    String balanceId = UUID.randomUUID().toString();
    String receiptFileName = isOutgoing ? this.receiptStorageService.store(balanceId, receipt) : null;

    Balance balance = Balance
        .builder()
        .id(balanceId)
        .type(balanceDto.getType())
        .value(balanceDto.getValue())
        .responsible(loggedUserDocument)
        .responsibleName(loggedUserName)
        .balanceDate(balanceDto.getBalanceDate())
        .paymentMethod(balanceDto.getPaymentMethod())
        .description(balanceDto.getDescription())
        .category(balanceDto.getCategory())
        .incomingType(balanceDto.getIncomingType())
        .createdAt(Instant.now())
        .updatedAt(Instant.now())
        .status(BalanceStatus.PENDING)
        .receiptFileName(receiptFileName)
        .build();

    Balance savedBalance;
    try {
      savedBalance = this.balanceRepository.save(balance);
    } catch (RuntimeException exception) {
      deleteOrphanReceipt(receiptFileName);
      throw exception;
    }

    logger.info(
        BalanceService.class,
        "new balance with id - " + balance.getId() + " created with success");

    return savedBalance;
  }

  private void deleteOrphanReceipt(String receiptFileName) {
    if (receiptFileName == null) {
      return;
    }

    try {
      this.receiptStorageService.delete(receiptFileName);
    } catch (RuntimeException exception) {
      logger.error(BalanceService.class, "ERROR ON DELETE ORPHAN RECEIPT - " + receiptFileName);
    }
  }

  public ReceiptFileDto getReceipt(String id, String loggedUserDocument, String loggedUserRole) {
    Balance balance = this.balanceRepository.findById(id).orElseThrow(ReceiptNotFoundException::new);

    if (!UserRoles.ADMIN.toString().equals(loggedUserRole)
        && !loggedUserDocument.equals(balance.getResponsible())) {
      throw new ReceiptAccessDeniedException();
    }

    if (balance.getReceiptFileName() == null) {
      throw new ReceiptNotFoundException();
    }

    return this.receiptStorageService.load(balance.getReceiptFileName());
  }

  @Transactional
  public Balance update(String id, UpdateBalanceDto updateBalanceDto) {
    try {
      Balance balance = this.balanceRepository.findById(id)
          .orElseThrow(() -> new RuntimeException("Balance not found"));

      if (!balance.getStatus().equals(BalanceStatus.PENDING)) {
        String errorMessage = "ONLY PENDING BALANCES CAN BE UPDATED";
        throw new RuntimeException(errorMessage);
      }

      balance.setStatus(updateBalanceDto.status());
      balance.setIncomingType(updateBalanceDto.incomingType());
      balance.setCategory(updateBalanceDto.category());
      balance.setDescription(updateBalanceDto.description());
      balance.setUpdatedAt(Instant.now());

      return this.balanceRepository.save(balance);
    } catch (Exception e) {
      String errorMessage = "Error on update balance " + e.getMessage();
      throw new RuntimeException(errorMessage);
    }
  }

  public List<Balance> findAll() {
    return this.balanceRepository.findAll();
  }

  public List<Balance> findAllByDate(
      Instant startDate,
      Instant endDate,
      String loggedUserDocument,
      String loggedUserRole) {

    if (UserRoles.COMMON.toString().equals(loggedUserRole)) {
      return this.balanceRepository.findByBalanceDateBetweenAndResponsibleOrderByBalanceDate(
          startDate,
          endDate,
          loggedUserDocument);

    }

    return this.balanceRepository.findByBalanceDateBetweenOrderByBalanceDate(startDate, endDate);
  }

  public Balance findById(String id) {
    try {
      return this.balanceRepository
          .findById(id)
          .orElseThrow(() -> new RuntimeException("Balance not found"));
    } catch (Exception e) {
      String errorMessage = "Error on find Balance by ID " + e.getMessage();
      throw new RuntimeException(errorMessage);
    }
  }

  @Transactional
  public Balance approveBalance(
      String id,
      String loggedUserDocument,
      String loggedUserRole) {
    try {
      Balance balance = this.balanceRepository.findById(id)
          .orElseThrow(() -> new RuntimeException("Balance not found"));

      if (balance.getResponsible().equals(loggedUserDocument)) {
        String errorMessage = "BALANCE RESPONSIBLE AND BALANCE APPROVER CANNOT BE THE SAME USER";
        throw new RuntimeException(errorMessage);
      }

      balance.setStatus(BalanceStatus.APPROVED);
      balance.setApprovedBy(loggedUserDocument);
      balance.setApprovedAt(Instant.now());
      this.balanceRepository.save(balance);
      return balance;
    } catch (Exception e) {
      String errorMessage = "Error on approve balance " + e.getMessage();
      throw new RuntimeException(errorMessage);
    }
  }

  @Transactional
  public Balance rejectBalance(String id, String loggedUserDocument, String loggedUserRole) {
    try {
      Balance balance = this.balanceRepository.findById(id)
          .orElseThrow(() -> new RuntimeException("Balance not found"));

      if (balance.getStatus().toString().equals(BalanceStatus.APPROVED.toString())) {
        String errorMessage = "CANNOT REJECT AN APPROVED BALANCE ";
        throw new RuntimeException(errorMessage);
      }

      if (UserRoles.COMMON.toString().equals(loggedUserRole) && !balance.getResponsible().equals(loggedUserDocument)) {
        String errorMessage = "USER WITH ROLE [" + loggedUserRole + "] CANNOT REJECT A BALANCE OF ANOTHER USER";
        throw new RuntimeException(errorMessage);
      }

      balance.setStatus(BalanceStatus.REJECTED);
      balance.setRejectedBy(loggedUserDocument);
      balance.setRejectedAt(Instant.now());
      this.balanceRepository.save(balance);
      return balance;
    } catch (Exception e) {
      String errorMessage = "ERROR ON REJECT BALANCE - " + e.getMessage();
      throw new RuntimeException(errorMessage);
    }
  }

  @Transactional
  public Balance removeBalance(String id, String loggedUserDocument, String loggedUserRole) {
    try {
      Balance balance = this.balanceRepository.findById(id)
          .orElseThrow(() -> new RuntimeException("Balance not found"));

      if (balance.getStatus().toString().equals(BalanceStatus.APPROVED.toString())) {
        String errorMessage = "CANNOT REJECT AN APPROVED BALANCE";
        throw new RuntimeException(errorMessage);
      }

      if (UserRoles.COMMON.toString().equals(loggedUserRole) && !balance.getResponsible().equals(loggedUserDocument)) {
        String errorMessage = "USER WITH ROLE [" + loggedUserRole + "] CANNOT REJECT A BALANCE OF ANOTHER USER";
        throw new RuntimeException(errorMessage);
      }

      balance.setStatus(BalanceStatus.REMOVED);
      balance.setRejectedBy(loggedUserDocument);
      balance.setRejectedAt(Instant.now());
      this.balanceRepository.save(balance);
      return balance;
    } catch (Exception e) {
      String errorMessage = "ERROR ON REJECT BALANCE - " + e.getMessage();
      throw new RuntimeException(errorMessage);
    }
  }

  public List<Balance> findAllApprovedBalancesByDate(Instant startDate, Instant endDate) {
    return this.balanceRepository.findByBalanceDateBetweenAndStatusOrderByBalanceDate(
        startDate,
        endDate,
        BalanceStatus.APPROVED);
  }

  public List<Balance> findAllIncomingBalancesByDate(Instant startDate, Instant endDate) {
    return this.balanceRepository
        .findByBalanceDateBetweenAndStatusAndTypeOrderByBalanceDate(
            startDate,
            endDate,
            BalanceStatus.APPROVED,
            BalanceTypes.INCOMING);
  }

  public List<Balance> findAllOutgoingBalancesByDate(Instant startDate, Instant endDate) {
    return this.balanceRepository
        .findByBalanceDateBetweenAndStatusAndTypeOrderByBalanceDate(
            startDate,
            endDate,
            BalanceStatus.APPROVED,
            BalanceTypes.OUTGOING);
  }

  public AccountingReportItemV2Dto extractAccountingReportV2(Instant startDate, Instant endDate) {
    try {
      List<Balance> balances = this.balanceRepository
          .findByBalanceDateBetweenAndStatusAndTypeAndIncomingTypeOrderByBalanceDate(
              startDate,
              endDate,
              BalanceStatus.APPROVED,
              BalanceTypes.INCOMING,
              BalanceIncomingTypes.OFICIAL);

      List<Balance> transferBalances = this.balanceRepository
          .findByBalanceDateBetweenAndStatusAndTypeAndIncomingTypeOrderByBalanceDate(
              startDate,
              endDate,
              BalanceStatus.APPROVED,
              BalanceTypes.INCOMING,
              BalanceIncomingTypes.TRANSFER);

      List<Balance> transferGeolBalances = this.balanceRepository
          .findByBalanceDateBetweenAndStatusAndTypeAndIncomingTypeOrderByBalanceDate(
              startDate,
              endDate,
              BalanceStatus.APPROVED,
              BalanceTypes.INCOMING,
              BalanceIncomingTypes.TRANSFER_GEOL);

      List<Balance> nonOficialBalances = this.balanceRepository
          .findByBalanceDateBetweenAndStatusAndTypeAndIncomingTypeOrderByBalanceDate(
              startDate,
              endDate,
              BalanceStatus.APPROVED,
              BalanceTypes.INCOMING,
              BalanceIncomingTypes.NON_OFICIAL);

      Tax tax = taxService.getTaxes();

      List<AccountingReportItemDto> responseTransferBalances = transferBalances.stream()
          .map(balance -> new AccountingReportItemDto(balance, tax))
          .toList();

      List<AccountingReportItemDto> responseBalances = balances.stream()
          .map(balance -> new AccountingReportItemDto(balance, tax))
          .toList();

      List<AccountingReportItemDto> responseTransferGeolBalances = transferGeolBalances.stream()
          .map(balance -> new AccountingReportItemDto(balance, tax))
          .toList();

      return AccountingReportItemV2Dto
          .builder()
          .balances(responseBalances)
          .transferBalances(responseTransferBalances)
          .transferGeolBalances(responseTransferGeolBalances)
          .nonOficialBalances(nonOficialBalances)
          .transferBalancesTotal(responseTransferBalances)
          .transferGeolBalancesTotal(responseTransferGeolBalances)
          .balancesTotal(responseBalances)
          .build();
    } catch (Exception exception) {
      String errorMessage = "ERROR ON EXTRACT BALANCE" + exception.getMessage();
      throw new RuntimeException(errorMessage);
    }
  }

  public List<Balance> findAllPendingBalances(String loggedUserDocument, String loggedUserRole) {
    if (UserRoles.COMMON.toString().equals(loggedUserRole)) {
      return this.balanceRepository
          .findByStatusAndResponsibleAndCategoryNotOrderByBalanceDate(
              BalanceStatus.PENDING,
              loggedUserDocument,
              "IMPORTAÇAO EXTRATO");
    }

    return this.balanceRepository.findByStatusAndCategoryNotOrderByBalanceDate(BalanceStatus.PENDING,
        "IMPORTAÇAO EXTRATO");
  }

  public List<Balance> findAllOfxImportPendingBalances(String loggedUserRole) {
    if (!UserRoles.ADMIN.toString().equals(loggedUserRole)) {
      return null;
    }

    return this.balanceRepository
        .findByStatusAndCategoryOrderByBalanceDate(BalanceStatus.PENDING, "IMPORTAÇAO EXTRATO");
  }

  public List<Balance> processBalancesByOfxFile(
      MultipartFile file,
      String loggedUserName,
      String loggedUserDocument) {
    try {

      AggregateUnmarshaller<ResponseEnvelope> aggregateUnmarshaller = new AggregateUnmarshaller<>(
          ResponseEnvelope.class);

      ResponseEnvelope responseEnvelope = aggregateUnmarshaller.unmarshal(file.getInputStream());

      BankStatementResponseTransaction bankStatementResponseTransaction = (BankStatementResponseTransaction) responseEnvelope
          .getMessageSets().getLast()
          .getResponseMessages().getFirst();

      List<Transaction> transactions = bankStatementResponseTransaction
          .getMessage()
          .getTransactionList()
          .getTransactions();

      if (transactions.isEmpty()) {
        logger.info(BalanceService.class, "No balances to process from OFX file");
        return null;
      }

      List<String> externalIds = transactions.stream()
          .map(Transaction::getId)
          .toList();

      List<Balance> existingBalances = balanceRepository.findByExternalIdIn(externalIds);
      Set<String> existingExternalIds = existingBalances.stream()
          .map(Balance::getExternalId)
          .collect(Collectors.toSet());

      List<Balance> result = new ArrayList<>();
      AtomicInteger counter = new AtomicInteger(1);

      for (Transaction transaction : transactions) {
        try {
          logger.info(this.getClass(), "processing item " + counter + "/" + transactions.size());

          if (existingExternalIds.contains(transaction.getId())) {
            logger.info(this.getClass(), "Balance with external id - " + transaction.getId() + " already exists");
            counter.incrementAndGet();
            continue;
          }

          Balance balance = Balance
              .builder()
              .id(UUID.randomUUID().toString())
              .type(transaction.getAmount() > 0 ? BalanceTypes.INCOMING : BalanceTypes.OUTGOING)
              .value((float) Math.abs(transaction.getAmount()))
              .responsible(loggedUserDocument)
              .responsibleName(loggedUserName)
              .balanceDate(transaction.getDatePosted().toInstant())
              .paymentMethod(PaymentMethods.MONEY)
              .description(transaction.getMemo())
              .category("IMPORTAÇAO EXTRATO")
              .incomingType(BalanceIncomingTypes.OFICIAL)
              .createdAt(Instant.now())
              .updatedAt(Instant.now())
              .status(BalanceStatus.PENDING)
              .externalId(transaction.getId())
              .build();

          result.add(balance);
          counter.incrementAndGet();

        } catch (Exception e) {
          logger.info(BalanceService.class, "Error on create balance with ID - " + transaction.getId());
          continue;
        }
      }

      List<Balance> balancesToSave = new ArrayList<>();
      int batchSize = 400;
      result.stream().forEach(item -> {
        balancesToSave.add(item);

        if (balancesToSave.size() == batchSize) {
          logger.info(BalanceService.class, "Batch size reached saving data...");
          balanceRepository.saveAll(balancesToSave);
          String successMessage = String.format("Total of %d messages saved", balancesToSave.size());
          logger.info(BalanceService.class, successMessage);
          balancesToSave.clear();
        }
      });

      balanceRepository.saveAll(balancesToSave);

      logger.info(BalanceService.class, "Total of: " + result.size() + " balances imported via OFX file");

      return result;
    } catch (Exception exception) {
      logger.error(BalanceService.class, "ERROR ON PROCESS OFX FILE");
      throw new OfxCreationException();
    }
  }

  public List<String> approveOrRejectMassive(List<String> ids, BalanceStatus status, String loggedUserDocument) {
    if (ids == null || ids.isEmpty()) {
      return new ArrayList<>();
    }

    List<String> updatedIds = new ArrayList<>();
    int batchSize = 100;

    for (int i = 0; i < ids.size(); i += batchSize) {
      List<String> batchIds = ids.subList(i, Math.min(i + batchSize, ids.size()));
      try {
        List<Balance> balances = balanceRepository.findAllById(batchIds);

        Set<String> retrievedIds = balances.stream()
            .map(Balance::getId)
            .collect(Collectors.toSet());

        for (String id : batchIds) {
          if (!retrievedIds.contains(id)) {
            logger.error(BalanceService.class, "ERROR ON UPDATE BALANCE WITH ID - " + id);
          }
        }

        List<Balance> balancesToSave = new ArrayList<>();
        List<String> batchUpdatedIds = new ArrayList<>();

        for (Balance balance : balances) {
          if (!balance.getResponsible().equals(loggedUserDocument)) {
            balance.setStatus(status);
            balancesToSave.add(balance);
            batchUpdatedIds.add(balance.getId());
          }
        }

        if (!balancesToSave.isEmpty()) {
          balanceRepository.saveAll(balancesToSave);
          updatedIds.addAll(batchUpdatedIds);
        }
      } catch (Exception exception) {
        logger.error(BalanceService.class, "ERROR ON BATCH UPDATE BALANCES FOR IDS - " + batchIds);
      }
    }

    logger.info(BalanceService.class, "TOTAL OF " + updatedIds.size() + " BALANCES UPDATED");

    return updatedIds;
  }

  public List<String> setIncomingTypeMassive(List<String> ids, BalanceIncomingTypes incomingType, String loggedUserDocument) {
    if (ids == null || ids.isEmpty()) {
      return new ArrayList<>();
    }

    List<String> updatedIds = new ArrayList<>();
    int batchSize = 100;

    for (int i = 0; i < ids.size(); i += batchSize) {
      List<String> batchIds = ids.subList(i, Math.min(i + batchSize, ids.size()));
      try {
        List<Balance> balances = balanceRepository.findAllById(batchIds);

        Set<String> retrievedIds = balances.stream()
            .map(Balance::getId)
            .collect(Collectors.toSet());

        for (String id : batchIds) {
          if (!retrievedIds.contains(id)) {
            logger.error(BalanceService.class, "ERROR ON UPDATE BALANCE WITH ID - " + id);
          }
        }

        List<Balance> balancesToSave = new ArrayList<>();
        List<String> batchUpdatedIds = new ArrayList<>();

        for (Balance balance : balances) {
          if (BalanceTypes.OUTGOING.equals(balance.getType())) {
            continue;
          }
          balance.setIncomingType(incomingType);
          balancesToSave.add(balance);
          batchUpdatedIds.add(balance.getId());
        }

        if (!balancesToSave.isEmpty()) {
          balanceRepository.saveAll(balancesToSave);
          updatedIds.addAll(batchUpdatedIds);
        }
      } catch (Exception exception) {
        logger.error(BalanceService.class, "ERROR ON BATCH UPDATE BALANCES FOR IDS - " + batchIds);
      }
    }

    logger.info(BalanceService.class, "TOTAL OF " + updatedIds.size() + " BALANCES UPDATED");

    return updatedIds;
  }

  public DashboardDataDto getDashboardData() {
    LocalDate today = LocalDate.now();
    Instant startDate = today
        .with(TemporalAdjusters.firstDayOfMonth())
        .atStartOfDay(ZoneId.systemDefault())
        .toInstant();

    Instant endDate = today
        .with(TemporalAdjusters.lastDayOfMonth())
        .atTime(23, 59, 59)
        .atZone(ZoneId.systemDefault())
        .toInstant();

    List<Balance> balances = this.balanceRepository
        .findByBalanceDateBetweenAndStatusOrderByBalanceDate(
            startDate,
            endDate,
            BalanceStatus.APPROVED);

    float totalIncomings = 0f;
    float totalOutgoings = 0f;

    for (Balance balance : balances) {
      if (BalanceTypes.INCOMING.equals(balance.getType())) {
        totalIncomings += balance.getValue();
      } else if (BalanceTypes.OUTGOING.equals(balance.getType())) {
        totalOutgoings += balance.getValue();
      }
    }

    return new DashboardDataDto(
        totalIncomings,
        totalOutgoings,
        totalIncomings - totalOutgoings);
  }
}
