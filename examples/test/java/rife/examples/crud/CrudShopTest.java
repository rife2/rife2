/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import rife.database.Datasource;
import rife.test.MockFileUpload;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static rife.examples.crud.Administrator.*;

class CrudShopTest {
    private CrudShop shop_;
    private Administrator admin_;

    @TempDir
    Path photos_;

    @BeforeEach
    void setup() {
        shop_ = new CrudShop(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_shop_test;DB_CLOSE_DELAY=-1", "sa", "", 5), photos_);
        admin_ = new Administrator(shop_);
        shop_.admin.install();
        shop_.seed();
    }

    @AfterEach
    void tearDown() {
        shop_.admin.remove();
    }

    @Test
    void theDashboardCountsEverythingAndLeadsToIt() {
        var page = admin_.open("/shop/");
        assertEquals("Overview · Corner Shop", page.title());
        assertEquals(List.of("Categories", "Products", "Orders"), page.select(".crud-card-label").eachText());
        assertEquals(List.of("3", "7", "7"), page.select(".crud-card-count").eachText());
        assertEquals("demo", page.selectFirst(".crud-env").text());
        assertEquals("https://example.com", page.selectFirst("nav.crud-links a:contains(Storefront)").attr("href"));
        assertEquals("http://localhost/shop-style", page.select("head link[rel=stylesheet]").last().attr("href"));

        page = admin_.open(page.selectFirst(".crud-cards a:contains(Orders)").attr("href"));
        assertEquals("Orders · Corner Shop", page.title());
        assertEquals("Orders", page.selectFirst("nav.crud-menu a[aria-current=page]").text());
        assertTrue(page.body().hasClass("crud-entity-orders"));
        assertTrue(page.body().hasClass("crud-page-browse"));
    }

    @Test
    void theStylesOfTheShopAreServed() {
        var response = admin_.conversation.doRequest("/shop-style");
        assertTrue(response.getContentType().startsWith("text/css"));
        assertTrue(response.getText().contains("--crud-accent"));
    }

    @Test
    void productsAreBrowsedSearchedSortedAndPaged() {
        var page = admin_.open("/shop/products");
        assertEquals("Products: 7", page.selectFirst(".crud-count").text());
        assertEquals(5, page.select("tbody tr").size());
        // the category shows by its name and the price by what the shop charges
        assertEquals("Tea", column(page, "categoryId").get(0));
        assertEquals("€ 6.50", column(page, "price").get(0));
        assertEquals("Sold out", row(page, "Sencha").selectFirst(".crud-badge-out").text());

        page = admin_.click(page, "2");
        assertEquals(List.of("Ethiopia Guji", "Decaf Colombia"), column(page, "name"));
        assertEquals("2", page.selectFirst(".crud-page-current").text());

        page = admin_.submit(page, "form.crud-search", "crudSearch", "cof-");
        assertEquals("Products matching 'cof-': 3", page.selectFirst(".crud-count").text());
        assertEquals(List.of("House Espresso", "Ethiopia Guji", "Decaf Colombia"), column(page, "name"));

        page = admin_.click(page, "Price");
        assertEquals(List.of("€ 11.00", "€ 12.00", "€ 14.50"), column(page, "price"));
        assertEquals("ascending", page.selectFirst("th.crud-col-price").attr("aria-sort"));
        page = admin_.open(page.selectFirst("th.crud-col-price a").attr("href"));
        assertEquals(List.of("€ 14.50", "€ 12.00", "€ 11.00"), column(page, "price"));
        // the search is still there after sorting, and its field still holds it
        assertEquals("cof-", page.selectFirst("input[name=crudSearch]").val());

        page = admin_.click(page, "Show all");
        assertEquals("Products: 7", page.selectFirst(".crud-count").text());
        // and showing everything kept the order
        assertEquals("€ 14.50", column(page, "price").get(0));

        page = admin_.submit(page, "form.crud-search", "crudSearch", "100%");
        assertEquals("Nothing matches '100%'.", page.selectFirst(".crud-empty p").text());
    }

    @Test
    void aProductIsAddedAfterItsMistakesAreCorrected() {
        var page = admin_.click(admin_.open("/shop/products"), "Add Product");
        assertEquals("Add Product · Corner Shop", page.title());
        assertEquals(List.of("Catalog", "Sales"), page.select("fieldset.crud-section > legend").eachText());
        assertEquals("Three capitals, a hyphen and four digits, like TEA-0042.", page.getElementById("crud-sku-help").text());
        assertTrue(page.getElementById("crud-active").hasAttr("checked"));
        assertFormIsLabelled(page);

        page = admin_.submit(page, "form.crud-form",
            "name", "", "sku", "tea-1", "categoryId", "99", "price", "-2", "stock", "many");
        assertEquals(200, admin_.status);
        var errors = errors(page);
        assertEquals(5, errors.size(), errors.toString());
        assertTrue(errors.containsAll(List.of("Name is required.", "SKU isn't written the way it has to be.",
            "Category has to be chosen.", "Price has to be at least 0.00.", "Stock has to be a number.")), errors.toString());
        assertEquals("SKU isn't written the way it has to be.", page.getElementById("crud-sku-error").text());
        // nothing that was typed is lost
        assertEquals("tea-1", page.getElementById("crud-sku").val());
        assertEquals("many", page.getElementById("crud-stock").val());
        assertFormIsLabelled(page);
        assertEquals(7, shop_.products.count());

        // a SKU that another product has
        page = admin_.submit(page, "form.crud-form",
            "name", "Gunpowder", "sku", "TEA-0001", "categoryId", "1", "price", "5.75", "stock", "12");
        assertEquals(List.of("SKU is already taken."), errors(page));

        // typed in lowercase, it's stored in capitals
        page = admin_.submit(page, "form.crud-form", "sku", " tea-0005");
        assertEquals("Product \"Gunpowder\" has been added.", flash(page));
        assertEquals("TEA-0005", column(page, "sku").get(column(page, "name").indexOf("Gunpowder")));
        assertEquals("good", flashKind(page));
        assertEquals(8, shop_.products.count());
    }

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    private static MockFileUpload photo(String name, byte[] content) {
        // a browser guesses the type from the name
        return new MockFileUpload(name, new ByteArrayInputStream(content), "image/png");
    }

    @Test
    void aProductPhotoIsKeptOnDiskAndShownOnItsPage()
    throws Exception {
        var page = admin_.press(row(admin_.open("/shop/products"), "Earl Grey"), "Edit");
        var id = shop_.products.restoreFirst(shop_.products.getRestoreQuery().where("name", "=", "Earl Grey")).getId();

        // what isn't an image is refused, whatever its name says
        page = admin_.submitWithFile(page, "form.crud-form", "photo", photo("tea.png", "<script>".getBytes()));
        assertEquals("A photo is a PNG or a JPEG image.", page.getElementById("crud-photo-error").text());
        assertNull(shop_.products.restore(id).getPhoto());

        page = admin_.submitWithFile(page, "form.crud-form", "photo", photo("tea.png", PNG));
        assertEquals("Product \"Earl Grey\" has been updated.", flash(page));
        assertEquals("image/png", shop_.products.restore(id).getPhoto());
        assertArrayEquals(PNG, Files.readAllBytes(photos_.resolve("product-" + id)));

        page = admin_.press(row(page, "Earl Grey"), "Edit");
        var image = page.selectFirst("#crud-photo-current img.shop-photo");
        assertNotNull(image, page.selectFirst("main").toString());
        assertEquals("Photo of Earl Grey", image.attr("alt"));
        var download = admin_.conversation.doRequest(image.attr("src"));
        assertTrue(download.getContentType().startsWith("image/png"), download.getContentType());
        assertArrayEquals(PNG, download.getBytes());

        // a product is only deleted once it's inactive, and its photo goes with it
        page = admin_.submit(page, "form.crud-form", "active", null, "stock", "0");
        page = admin_.submit(admin_.press(row(page, "Earl Grey"), "Delete"), "form.crud-form");
        assertEquals("Product \"Earl Grey\" has been deleted.", flash(page));
        assertNull(shop_.products.restore(id));
        assertFalse(Files.exists(photos_.resolve("product-" + id)));
    }

    @Test
    void anEditComesBackToTheRowItChanged() {
        var page = admin_.click(admin_.open("/shop/products"), "2");
        page = admin_.press(row(page, "Decaf Colombia"), "Edit");
        assertEquals("Edit Product \"Decaf Colombia\" · Corner Shop", page.title());
        assertTrue(page.body().hasClass("crud-page-edit"));
        assertEquals("12.00", page.getElementById("crud-price").val());
        assertFormIsLabelled(page);

        page = admin_.submit(page, "form.crud-form", "price", "12.50");
        assertEquals("Product \"Decaf Colombia\" has been updated.", flash(page));
        // back on the second page, with the row pointed out
        assertEquals("2", page.selectFirst(".crud-page-current").text());
        assertEquals("Decaf Colombia", admin_.targetRow(page).child(0).text());
        assertEquals("€ 12.50", row(page, "Decaf Colombia").selectFirst(".crud-col-price").text());
    }

    @Test
    void aHookRefusesToDeactivateWhatIsStillInStock() {
        var page = admin_.press(row(admin_.open("/shop/products"), "Earl Grey"), "Edit");
        page = admin_.submit(page, "form.crud-form", "active", null);
        assertEquals(List.of("A product that still has stock can't be deactivated."), errors(page));
        assertTrue(shop_.products.restore(1).isActive());
        // the form still holds what was submitted
        assertFalse(page.getElementById("crud-active").hasAttr("checked"));

        // the rule is about deactivating: an inactive product with stock can
        // still be edited, and stocked up
        page = admin_.submit(admin_.press(row(admin_.open("/shop/products"), "Chai Blend"), "Edit"), "form.crud-form", "stock", "5");
        assertEquals("Product \"Chai Blend\" has been updated.", flash(page));
        page = admin_.submit(admin_.press(row(page, "Chai Blend"), "Edit"), "form.crud-form", "price", "7.50");
        assertEquals("Product \"Chai Blend\" has been updated.", flash(page));
        assertEquals(5, shop_.products.restore(4).getStock());
    }

    @Test
    void twoPeopleEditingTheSameProductDontOverwriteEachOther() {
        var somebody_else = new Administrator(shop_);
        var mine = admin_.press(row(admin_.open("/shop/products"), "Earl Grey"), "Edit");
        var theirs = somebody_else.press(row(somebody_else.open("/shop/products"), "Earl Grey"), "Edit");

        somebody_else.submit(theirs, "form.crud-form", "price", "7.00", "stock", "20");

        var page = admin_.submit(mine, "form.crud-form", "name", "Earl Grey Supreme", "price", "6.75");
        assertEquals(List.of("This Product was changed while you were editing it. " +
                             "Each field that differs shows what is stored now, and saving again overwrites it."), errors(page));
        assertEquals("Now stored: 7.00", page.getElementById("crud-price-conflict").text());
        assertEquals("Now stored: Earl Grey", page.getElementById("crud-name-conflict").text());
        assertEquals("Now stored: 20", page.getElementById("crud-stock-conflict").text());
        assertEquals("6.75", page.getElementById("crud-price").val());
        assertFormIsLabelled(page);
        assertEquals("7.00", shop_.products.restore(1).getPrice().toString());

        page = admin_.submit(page, "form.crud-form", "stock", "20");
        assertEquals("Product \"Earl Grey Supreme\" has been updated.", flash(page));
        var stored = shop_.products.restore(1);
        assertEquals("Earl Grey Supreme", stored.getName());
        assertEquals("6.75", stored.getPrice().toString());
        assertEquals(20, stored.getStock());
    }

    @Test
    void onlyDiscontinuedProductsCanBeDeleted() {
        var page = admin_.open("/shop/products");
        // an active product also leads to its page in the storefront
        assertEquals(List.of("Edit", "Storefront", "Restock"), offered(row(page, "Earl Grey")));
        assertEquals("https://example.com/products/TEA-0001", row(page, "Earl Grey").selectFirst("a:contains(Storefront)").attr("href"));
        assertEquals(List.of("Edit", "Delete"), offered(row(page, "Chai Blend")));

        // typing the address of the deletion doesn't get around it
        page = admin_.open("/shop/products/delete/1");
        assertEquals("Product \"Earl Grey\" can't be deleted.", flash(page));
        assertEquals("warn", flashKind(page));
        // nor does posting a deletion form, with its token, to its address
        var form = (org.jsoup.nodes.FormElement) admin_.press(row(admin_.open("/shop/products"), "Chai Blend"), "Delete").selectFirst("form.crud-form");
        form.attr("action", form.attr("action").replaceFirst("/delete/\\d+", "/delete/1"));
        page = admin_.submit(form);
        assertEquals("Product \"Earl Grey\" can't be deleted.", flash(page));
        assertEquals(7, shop_.products.count());

        page = admin_.press(row(page, "Chai Blend"), "Delete");
        assertEquals("Delete Product \"Chai Blend\" · Corner Shop", page.title());
        assertEquals("This can't be undone.", page.selectFirst(".crud-warning").text());
        assertEquals("Chai Blend", page.selectFirst("dd.crud-col-name").text());
        page = admin_.submit(page, "form.crud-form");
        assertEquals("Product \"Chai Blend\" has been deleted.", flash(page));
        assertEquals(6, shop_.products.count());
        assertEquals(List.of("removed TEA-0004 from the storefront"), shop_.audit);
    }

    @Test
    void aCategoryThatStillHoldsProductsIsRefusedWithAReason() {
        var page = admin_.press(row(admin_.open("/shop/category"), "Tea"), "Delete");
        page = admin_.submit(page, "form.crud-form");
        assertEquals("Move the 4 products of Tea to another category first.", flash(page));
        assertEquals("warn", flashKind(page));
        assertEquals(3, shop_.categories.count());

        // one product is counted as one
        var gifts = shop_.categories.restoreFirst(shop_.categories.getRestoreQuery().where("name", "=", "Gifts"));
        var chai = shop_.products.restore(4);
        var kept = chai.getCategoryId();
        chai.setCategoryId(gifts.getId());
        shop_.products.save(chai);
        page = admin_.submit(admin_.press(row(page, "Gifts"), "Delete"), "form.crud-form");
        assertEquals("Move the product of Gifts to another category first.", flash(page));
        chai.setCategoryId(kept);
        shop_.products.save(chai);

        page = admin_.submit(admin_.press(row(page, "Gifts"), "Delete"), "form.crud-form");
        assertEquals("Category \"Gifts\" has been deleted.", flash(page));
    }

    @Test
    void restockingIsOneClick() {
        var page = admin_.press(row(admin_.open("/shop/products"), "Sencha"), "Restock");
        assertEquals("10 more of Sencha are in stock.", flash(page));
        assertEquals("Sencha", admin_.targetRow(page).child(0).text());
        assertEquals("10", row(page, "Sencha").selectFirst(".crud-col-stock").text());
    }

    @Test
    void anOrderGoesThroughItsWorkflow() {
        var page = admin_.open("/shop/orders");
        assertEquals("new", row(page, "CS-1001").selectFirst(".crud-badge-new").text());
        assertEquals(List.of("Edit", "Mark paid", "Cancel"), offered(row(page, "CS-1001")));
        assertEquals(List.of("Edit", "Ship", "Cancel"), offered(row(page, "CS-1002")));
        // a shipped order can't be changed anymore
        assertEquals(List.of(), offered(row(page, "CS-1003")));
        assertEquals("Order \"CS-1003\" can't be edited.", flash(admin_.open("/shop/orders/edit/3")));
        page = admin_.open("/shop/orders");
        assertEquals(List.of("Edit", "Delete"), offered(row(page, "CS-1004")));
        // the status isn't a field, it only changes through the actions
        assertNull(admin_.press(row(page, "CS-1001"), "Edit").getElementById("crud-status"));

        // paying happens at once
        page = admin_.press(row(page, "CS-1001"), "Mark paid");
        assertEquals("Order CS-1001 has been paid.", flash(page));
        assertEquals("CS-1001", admin_.targetRow(page).child(0).text());
        assertEquals(List.of("Edit", "Ship", "Cancel"), offered(row(page, "CS-1001")));

        // shipping asks first
        page = admin_.press(row(page, "CS-1001"), "Ship");
        assertEquals("Ship: Order \"CS-1001\" · Corner Shop", page.title());
        assertEquals("Ship: Order \"CS-1001\"", page.selectFirst("h1").text());
        assertEquals("CS-1001", page.selectFirst("dd.crud-col-reference").text());
        assertEquals("paid", shop_.orders.restore(1).getStatus());
        // changing your mind leads back without anything having happened
        assertEquals("Orders · Corner Shop", admin_.click(page, "Cancel").title());
        assertEquals("paid", shop_.orders.restore(1).getStatus());

        page = admin_.submit(page, "form.crud-form");
        assertEquals("Order CS-1001 is on its way.", flash(page));
        assertEquals("shipped", shop_.orders.restore(1).getStatus());
        // a shipped order isn't changed anymore
        assertEquals(List.of(), offered(row(page, "CS-1001")));
        assertEquals("Order \"CS-1001\" can't be edited.", flash(admin_.open("/shop/orders/edit/1")));
        assertEquals("20.50", shop_.orders.restore(1).getTotal().toString());

        assertEquals(List.of("paid CS-1001", "shipped CS-1001"), shop_.audit);
    }

    @Test
    void anActionThatNoLongerAppliesSaysSo() {
        var somebody_else = new Administrator(shop_);
        var page = admin_.open("/shop/orders");
        somebody_else.press(row(somebody_else.open("/shop/orders"), "CS-1001"), "Mark paid");

        page = admin_.press(row(page, "CS-1001"), "Mark paid");
        assertEquals("The 'Mark paid' action doesn't apply to Order \"CS-1001\".", flash(page));
        assertEquals("warn", flashKind(page));
    }

    @Test
    void anOrderIsAddedWithADateAndAnEmailAddress() {
        var page = admin_.click(admin_.open("/shop/orders"), "Add Order");
        assertEquals("date", page.getElementById("crud-placedOn").attr("type"));
        assertEquals("email", page.getElementById("crud-customerEmail").attr("type"));

        page = admin_.submit(page, "form.crud-form",
            "reference", "CS-1001", "customerEmail", "nobody", "placedOn", "yesterday", "total", "12");
        var errors = errors(page);
        assertTrue(errors.containsAll(List.of("Reference is already taken.", "Customer has to be an email address.", "Placed On has to be a date.")), errors.toString());

        page = admin_.submit(page, "form.crud-form",
            "reference", "CS-2001", "customerEmail", "ada@example.com", "placedOn", "2026-12-12");
        assertEquals("Order \"CS-2001\" has been added.", flash(page));
        // a page holds five orders, and the addition lands on the second,
        // which holds the eighth
        assertEquals("2", page.selectFirst(".crud-page-current").text());
        assertEquals("2026-12-12", row(page, "CS-2001").selectFirst(".crud-col-placedOn").text());
        assertEquals("new", row(page, "CS-2001").selectFirst(".crud-col-status").text());
        assertEquals(List.of("added CS-2001"), shop_.audit);
    }

    @Test
    void whatIsGoneIsReportedInsteadOfFailing() {
        var page = admin_.open("/shop/orders/edit/999");
        assertEquals("Order 999 no longer exists.", flash(page));
        assertEquals("Orders · Corner Shop", page.title());
    }

    @Test
    void theLowStockPageListsWhatRunsOut() {
        var page = admin_.open("/shop/");
        page = admin_.click(page, "Low stock");
        assertEquals("Low stock · Corner Shop", page.title());
        assertNotNull(page.selectFirst("nav a.crud-current"), "the menu marks the page");
        assertEquals(List.of("Sencha 0", "Decaf Colombia 3"), page.select(".crud-custom tbody tr").eachText());

        // what is restocked leaves the list
        admin_.press(row(admin_.open("/shop/products"), "Sencha"), "Restock");
        page = admin_.open("/shop/stock");
        assertEquals(List.of("Decaf Colombia 3"), page.select(".crud-custom tbody tr").eachText());

        // a name is shown as text, whatever it holds
        var decaf = shop_.products.restore(7);
        decaf.setName("Decaf <b>Colombia</b> & Co");
        shop_.products.save(decaf);
        page = admin_.open("/shop/stock");
        assertEquals(List.of("Decaf <b>Colombia</b> & Co 3"), page.select(".crud-custom tbody tr").eachText());
        assertNull(page.selectFirst(".crud-custom b"));

        // and an empty list says so
        decaf.setStock(20);
        shop_.products.save(decaf);
        page = admin_.open("/shop/stock");
        assertEquals("Every active product has at least 5 in stock.", page.selectFirst(".crud-custom").text());
    }
}
