/*
 * Copyright 2026 Kintsugi Technologies, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.trykintsugi.killbill.internal;

import com.fasterxml.jackson.core.Version;
import com.fasterxml.jackson.databind.cfg.PackageVersion;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.joda.time.LocalDate;
import org.killbill.billing.account.api.Account;
import org.killbill.billing.catalog.api.Currency;
import org.killbill.billing.invoice.api.Invoice;
import org.killbill.billing.invoice.api.InvoiceItem;
import org.killbill.billing.invoice.api.InvoiceItemType;
import org.mockito.Mockito;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class TestInvoiceRequestMapper {

    @Test(groups = "fast")
    public void testJacksonDatabindIsAtLeastPatchedVersion() {
        // Versions before 2.22.4 have known vulnerabilities, and the parent POM can silently restore one.
        final Version minimum = new Version(2, 22, 4, null, "com.fasterxml.jackson.core", "jackson-databind");
        Assert.assertTrue(PackageVersion.VERSION.compareTo(minimum) >= 0,
                "jackson-databind " + PackageVersion.VERSION + " is older than " + minimum);
    }

    @DataProvider(name = "amountsByCurrency")
    public Object[][] amountsByCurrency() {
        return new Object[][] {
            {"100", Currency.USD, "100.00"},
            {"99.994", Currency.USD, "99.99"},
            {"1.235", Currency.USD, "1.24"},
            {null, Currency.USD, "0.00"},
            {"1.235", Currency.KWD, "1.235"},
            {"0.004", Currency.KWD, "0.004"},
            {"-1.2345", Currency.KWD, "-1.235"},
            {null, Currency.KWD, "0.000"},
            {"100", Currency.JPY, "100"},
            // The JDK does not know BTC or GGP.
            {"0.00012345", Currency.BTC, "0.00012345"},
            {"1.235", Currency.GGP, "1.24"},
            // The JDK reports no minor unit for XDR.
            {"1.235", Currency.XDR, "1.24"},
        };
    }

    @Test(groups = "fast", dataProvider = "amountsByCurrency")
    public void testFormatAmountUsesTheCurrencyPrecision(
            final String amount, final Currency currency, final String expected) {
        final BigDecimal value = amount != null ? new BigDecimal(amount) : null;
        Assert.assertEquals(InvoiceRequestMapper.formatAmount(value, currency), expected);
    }

    @Test(groups = "fast")
    public void testFormatQuantityDefaultsToOne() {
        Assert.assertEquals(InvoiceRequestMapper.formatQuantity(null), "1");
        Assert.assertEquals(InvoiceRequestMapper.formatQuantity(new BigDecimal("2.0")), "2");
    }

    @Test(groups = "fast")
    public void testExternalChargeUsesDefaultProductLabels() {
        Assert.assertEquals(
                InvoiceRequestMapper.EXTERNAL_CHARGE_PRODUCT_EXTERNAL_ID, "EXTERNAL_CHARGE");
    }

    @Test(groups = "fast")
    public void testToEstimateRequestMapsInvoiceFields() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID itemId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");
        Mockito.when(account.getCountry()).thenReturn("US");
        Mockito.when(account.getPostalCode()).thenReturn("94105");
        Mockito.when(account.getStateOrProvince()).thenReturn("CA");
        Mockito.when(account.getCity()).thenReturn("San Francisco");
        Mockito.when(account.getAddress1()).thenReturn("1 Market St");
        Mockito.when(account.getEmail()).thenReturn("billing@example.com");
        Mockito.when(account.getName()).thenReturn("Example Inc");

        final InvoiceItem item = Mockito.mock(InvoiceItem.class);
        Mockito.when(item.getId()).thenReturn(itemId);
        Mockito.when(item.getAmount()).thenReturn(new BigDecimal("100.00"));
        Mockito.when(item.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(item.getDescription()).thenReturn("Widget");
        Mockito.when(item.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);
        Mockito.when(item.getPlanName()).thenReturn(null);
        Mockito.when(item.getPrettyProductName()).thenReturn(null);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceNumber()).thenReturn(42);
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(item));

        final ObjectNode request = InvoiceRequestMapper.toEstimateRequest(
                invoice, account, true, "tenant-1");

        Assert.assertEquals(request.path("currency_code").asText(), "USD");
        Assert.assertEquals(request.path("plugin_name").asText(), "killbill-kintsugi");
        Assert.assertEquals(request.path("tenant_id").asText(), "tenant-1");

        final ObjectNode document = (ObjectNode) request.path("documents").get(0);
        Assert.assertTrue(document.path("dry_run").asBoolean());
        Assert.assertEquals(document.path("transaction_date").asText(), "2026-01-15");
        Assert.assertEquals(document.path("invoice_number").asText(), "42");

        final ObjectNode line = (ObjectNode) document.path("line_items").get(0);
        Assert.assertEquals(line.path("external_id").asText(), itemId.toString());
        Assert.assertEquals(line.path("external_product_id").asText(), "EXTERNAL_CHARGE");
        Assert.assertFalse(line.has("product_category"));
        Assert.assertFalse(line.has("product_subcategory"));
    }

    @Test(groups = "fast")
    public void testSkipsTaxAndAdjustmentItems() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID taxableItemId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem taxableItem = Mockito.mock(InvoiceItem.class);
        Mockito.when(taxableItem.getId()).thenReturn(taxableItemId);
        Mockito.when(taxableItem.getAmount()).thenReturn(new BigDecimal("100.00"));
        Mockito.when(taxableItem.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(taxableItem.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);

        final InvoiceItem taxItem = Mockito.mock(InvoiceItem.class);
        Mockito.when(taxItem.getId()).thenReturn(UUID.randomUUID());
        Mockito.when(taxItem.getAmount()).thenReturn(new BigDecimal("8.25"));
        Mockito.when(taxItem.getInvoiceItemType()).thenReturn(InvoiceItemType.TAX);

        final InvoiceItem adjustmentItem = Mockito.mock(InvoiceItem.class);
        Mockito.when(adjustmentItem.getId()).thenReturn(UUID.randomUUID());
        Mockito.when(adjustmentItem.getAmount()).thenReturn(new BigDecimal("-10.00"));
        Mockito.when(adjustmentItem.getInvoiceItemType()).thenReturn(InvoiceItemType.ITEM_ADJ);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(taxableItem, taxItem, adjustmentItem));

        final ObjectNode request = InvoiceRequestMapper.toEstimateRequest(
                invoice, account, true, null);
        final ObjectNode document = (ObjectNode) request.path("documents").get(0);

        Assert.assertEquals(document.path("line_items").size(), 1);
        Assert.assertEquals(
                document.path("line_items").get(0).path("external_id").asText(),
                taxableItemId.toString());

        final Map<UUID, String> externalIds = InvoiceRequestMapper.externalIdsForInvoice(invoice);
        Assert.assertEquals(externalIds.size(), 1);
        Assert.assertEquals(externalIds.get(taxableItemId), taxableItemId.toString());
    }

    @Test(groups = "fast")
    public void testPlanNameIsMappedToProductFields() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID itemId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem item = Mockito.mock(InvoiceItem.class);
        Mockito.when(item.getId()).thenReturn(itemId);
        Mockito.when(item.getAmount()).thenReturn(new BigDecimal("10.00"));
        Mockito.when(item.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(item.getInvoiceItemType()).thenReturn(InvoiceItemType.RECURRING);
        Mockito.when(item.getPlanName()).thenReturn("basic-monthly");
        Mockito.when(item.getPrettyProductName()).thenReturn("Basic");

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(item));

        final ObjectNode request = InvoiceRequestMapper.toEstimateRequest(
                invoice, account, false, null);
        final ObjectNode line = (ObjectNode) request.path("documents").get(0).path("line_items").get(0);

        Assert.assertEquals(line.path("plan_name").asText(), "basic-monthly");
        Assert.assertEquals(line.path("external_product_id").asText(), "basic-monthly");
        Assert.assertEquals(line.path("product_name").asText(), "Basic");
        Assert.assertFalse(line.has("product_category"));
    }

    @Test(groups = "fast")
    public void testTaxMetadataEnrichesCustomerAndLines() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID itemId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem item = Mockito.mock(InvoiceItem.class);
        Mockito.when(item.getId()).thenReturn(itemId);
        Mockito.when(item.getAmount()).thenReturn(new BigDecimal("10.00"));
        Mockito.when(item.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(item.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(item));

        final AccountTaxMetadata metadata = AccountTaxMetadata.builder()
                .taxExempt(true)
                .customerUsageType("G")
                .taxCodeByInvoiceItemId(Map.of(itemId, "P0000000"))
                .build();

        final ObjectNode request = InvoiceRequestMapper.toEstimateRequest(
                invoice, account, true, null, metadata, new HashMap<>());
        final ObjectNode document = (ObjectNode) request.path("documents").get(0);
        final ObjectNode customer = (ObjectNode) document.path("customer");

        Assert.assertTrue(customer.path("exempt").asBoolean());
        Assert.assertEquals(customer.path("entity_use_code").asText(), "G");
        Assert.assertEquals(
                document.path("line_items").get(0).path("tax_code").asText(),
                "P0000000");
    }

    @Test(groups = "fast")
    public void testAviateShipToAddressOverridesAccountAddress() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID itemId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");
        Mockito.when(account.getCountry()).thenReturn("US");
        Mockito.when(account.getPostalCode()).thenReturn("78701");

        final InvoiceItem item = Mockito.mock(InvoiceItem.class);
        Mockito.when(item.getId()).thenReturn(itemId);
        Mockito.when(item.getAmount()).thenReturn(new BigDecimal("10.00"));
        Mockito.when(item.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(item.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(item));

        final AccountTaxMetadata metadata = AccountTaxMetadata.builder()
                .source(AccountTaxMetadata.Source.AVIATE_BILLING_ACCOUNT)
                .companyName("CloudSprout Inc.")
                .taxRegistrationNumber("12-3456789")
                .shipToAddress(new TaxAddress(
                        "100 Main Street", null, "San Francisco", "CA", "US", "94105"))
                .build();

        final ObjectNode request = InvoiceRequestMapper.toEstimateRequest(
                invoice, account, true, null, metadata, new HashMap<>());
        final ObjectNode document = (ObjectNode) request.path("documents").get(0);

        Assert.assertEquals(document.path("ship_to").path("postal_code").asText(), "94105");
        Assert.assertEquals(document.path("customer").path("name").asText(), "CloudSprout Inc.");
        Assert.assertEquals(
                document.path("customer").path("tax_registration_number").asText(),
                "12-3456789");
    }

    @Test(groups = "fast")
    public void testReturnEstimateUsesExternalChargeProductId() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID chargeId = UUID.randomUUID();
        final UUID adjId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem charge = Mockito.mock(InvoiceItem.class);
        Mockito.when(charge.getId()).thenReturn(chargeId);
        Mockito.when(charge.getAmount()).thenReturn(new BigDecimal("100.00"));
        Mockito.when(charge.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(charge.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);
        Mockito.when(charge.getPlanName()).thenReturn(null);
        Mockito.when(charge.getPrettyProductName()).thenReturn(null);

        final InvoiceItem adj = Mockito.mock(InvoiceItem.class);
        Mockito.when(adj.getId()).thenReturn(adjId);
        Mockito.when(adj.getAmount()).thenReturn(new BigDecimal("-25.00"));
        Mockito.when(adj.getInvoiceItemType()).thenReturn(InvoiceItemType.ITEM_ADJ);
        Mockito.when(adj.getLinkedItemId()).thenReturn(chargeId);
        Mockito.when(adj.getDescription()).thenReturn(null);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(charge, adj));

        final ObjectNode request = InvoiceRequestMapper.toReturnEstimateRequest(
                invoice, account, true, null, AccountTaxMetadata.empty(), List.of(adj));

        Assert.assertNotNull(request);
        final ObjectNode document = (ObjectNode) request.path("documents").get(0);
        Assert.assertEquals(document.path("document_kind").asText(), "return");
        Assert.assertEquals(document.path("id").asText(), invoiceId + ":adj-return");

        final ObjectNode line = (ObjectNode) document.path("line_items").get(0);
        Assert.assertEquals(line.path("external_id").asText(), adjId.toString());
        Assert.assertEquals(line.path("item_type").asText(), "ITEM_ADJ");
        Assert.assertEquals(line.path("external_product_id").asText(), "EXTERNAL_CHARGE");
        Assert.assertFalse(line.has("product_category"));
        Assert.assertFalse(line.has("product_subcategory"));
        Assert.assertFalse(line.has("plan_name"));
        Assert.assertFalse(line.has("product_name"));
    }

    @Test(groups = "fast")
    public void testReturnEstimateInheritsPlanFromLinkedItem() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID chargeId = UUID.randomUUID();
        final UUID adjId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem charge = Mockito.mock(InvoiceItem.class);
        Mockito.when(charge.getId()).thenReturn(chargeId);
        Mockito.when(charge.getAmount()).thenReturn(new BigDecimal("100.00"));
        Mockito.when(charge.getInvoiceItemType()).thenReturn(InvoiceItemType.RECURRING);
        Mockito.when(charge.getPlanName()).thenReturn("basic-monthly");
        Mockito.when(charge.getPrettyProductName()).thenReturn("Basic");

        final InvoiceItem adj = Mockito.mock(InvoiceItem.class);
        Mockito.when(adj.getId()).thenReturn(adjId);
        Mockito.when(adj.getAmount()).thenReturn(new BigDecimal("-10.00"));
        Mockito.when(adj.getInvoiceItemType()).thenReturn(InvoiceItemType.ITEM_ADJ);
        Mockito.when(adj.getLinkedItemId()).thenReturn(chargeId);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(charge, adj));

        final ObjectNode request = InvoiceRequestMapper.toReturnEstimateRequest(
                invoice, account, true, null, AccountTaxMetadata.empty(), List.of(adj));

        final ObjectNode line = (ObjectNode) request.path("documents").get(0).path("line_items").get(0);
        Assert.assertEquals(line.path("plan_name").asText(), "basic-monthly");
        Assert.assertEquals(line.path("external_product_id").asText(), "basic-monthly");
        Assert.assertEquals(line.path("product_name").asText(), "Basic");
        Assert.assertFalse(line.has("product_category"));
    }


    @Test(groups = "fast")
    public void testExternalChargeWithDisplayNameStillUsesSentinelProductId() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID itemId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem item = Mockito.mock(InvoiceItem.class);
        Mockito.when(item.getId()).thenReturn(itemId);
        Mockito.when(item.getAmount()).thenReturn(new BigDecimal("50.00"));
        Mockito.when(item.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(item.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);
        Mockito.when(item.getPlanName()).thenReturn(null);
        Mockito.when(item.getPrettyProductName()).thenReturn("One-time setup fee");

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(item));

        final ObjectNode line = (ObjectNode) InvoiceRequestMapper.toEstimateRequest(
                invoice, account, true, null).path("documents").get(0).path("line_items").get(0);

        Assert.assertEquals(line.path("external_product_id").asText(), "EXTERNAL_CHARGE");
        Assert.assertEquals(line.path("product_name").asText(), "One-time setup fee");
        Assert.assertFalse(line.has("plan_name"));
        Assert.assertFalse(line.has("product_category"));
    }

    @Test(groups = "fast")
    public void testReturnExternalChargeWithDisplayNameStillUsesSentinelProductId() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID chargeId = UUID.randomUUID();
        final UUID adjId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem charge = Mockito.mock(InvoiceItem.class);
        Mockito.when(charge.getId()).thenReturn(chargeId);
        Mockito.when(charge.getAmount()).thenReturn(new BigDecimal("100.00"));
        Mockito.when(charge.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);
        Mockito.when(charge.getPlanName()).thenReturn(null);
        Mockito.when(charge.getPrettyProductName()).thenReturn("Hardware add-on");

        final InvoiceItem adj = Mockito.mock(InvoiceItem.class);
        Mockito.when(adj.getId()).thenReturn(adjId);
        Mockito.when(adj.getAmount()).thenReturn(new BigDecimal("-25.00"));
        Mockito.when(adj.getInvoiceItemType()).thenReturn(InvoiceItemType.ITEM_ADJ);
        Mockito.when(adj.getLinkedItemId()).thenReturn(chargeId);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(charge, adj));

        final ObjectNode line = (ObjectNode) InvoiceRequestMapper.toReturnEstimateRequest(
                invoice, account, true, null, AccountTaxMetadata.empty(), List.of(adj)
        ).path("documents").get(0).path("line_items").get(0);

        Assert.assertEquals(line.path("external_product_id").asText(), "EXTERNAL_CHARGE");
        Assert.assertEquals(line.path("product_name").asText(), "Hardware add-on");
        Assert.assertFalse(line.has("product_category"));
    }


    @Test(groups = "fast")
    public void testBlankPlanNameFallsBackToExternalChargeSentinel() {
        final UUID accountId = UUID.randomUUID();
        final UUID invoiceId = UUID.randomUUID();
        final UUID itemId = UUID.randomUUID();

        final Account account = Mockito.mock(Account.class);
        Mockito.when(account.getId()).thenReturn(accountId);
        Mockito.when(account.getExternalKey()).thenReturn("acct-ext");

        final InvoiceItem item = Mockito.mock(InvoiceItem.class);
        Mockito.when(item.getId()).thenReturn(itemId);
        Mockito.when(item.getAmount()).thenReturn(new BigDecimal("10.00"));
        Mockito.when(item.getQuantity()).thenReturn(BigDecimal.ONE);
        Mockito.when(item.getInvoiceItemType()).thenReturn(InvoiceItemType.EXTERNAL_CHARGE);
        Mockito.when(item.getPlanName()).thenReturn("  ");
        Mockito.when(item.getPrettyProductName()).thenReturn(null);

        final Invoice invoice = Mockito.mock(Invoice.class);
        Mockito.when(invoice.getId()).thenReturn(invoiceId);
        Mockito.when(invoice.getAccountId()).thenReturn(accountId);
        Mockito.when(invoice.getCurrency()).thenReturn(Currency.USD);
        Mockito.when(invoice.getInvoiceDate()).thenReturn(new LocalDate(2026, 1, 15));
        Mockito.when(invoice.getInvoiceItems()).thenReturn(List.of(item));

        final ObjectNode line = (ObjectNode) InvoiceRequestMapper.toEstimateRequest(
                invoice, account, true, null).path("documents").get(0).path("line_items").get(0);

        Assert.assertEquals(line.path("external_product_id").asText(), "EXTERNAL_CHARGE");
        Assert.assertFalse(line.has("plan_name"));
    }

}
