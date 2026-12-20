/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import rife.crud.CrudAdmin;
import rife.crud.CrudCell;
import rife.database.Datasource;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.Context;
import rife.engine.Router;
import rife.engine.Server;
import rife.engine.Site;
import rife.engine.elements.CsrfProtected;
import rife.examples.crud.models.Category;
import rife.examples.crud.models.Order;
import rife.examples.crud.models.Product;
import rife.resources.ResourceFinderClasspath;
import rife.template.Template;
import rife.tools.StringUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * The back office of a small shop: categories, the products in them, and
 * orders that go through a status workflow with actions instead of a field.
 */
public class CrudShop extends Site {
    public final Datasource datasource;
    public final GenericQueryManager<Category> categories;
    public final GenericQueryManager<Product> products;
    public final GenericQueryManager<Order> orders;
    public final List<String> audit = new ArrayList<>();
    public final Path photos;

    public CrudAdmin admin;

    public CrudShop() {
        this(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_shop;DB_CLOSE_DELAY=-1", "sa", "", 5));
    }

    public CrudShop(Datasource datasource) {
        this(datasource, temporaryDirectory());
    }

    public CrudShop(Datasource datasource, Path photos) {
        this.datasource = datasource;
        this.photos = photos;
        categories = GenericQueryManagerFactory.instance(datasource, Category.class);
        products = GenericQueryManagerFactory.instance(datasource, Product.class);
        // ORDER is a reserved word in SQL
        orders = GenericQueryManagerFactory.instance(datasource, Order.class, "shop_order");
    }

    public void setup() {
        var style = get("/shop-style", c -> {
            c.setContentType("text/css");
            c.print(ResourceFinderClasspath.instance().getContent("crud/shop.css"));
        });

        admin = new CrudAdmin(datasource)
            .title("Corner Shop")
            .environment("demo")
            .link("Storefront", "https://example.com")
            .head(c -> "<link rel=\"stylesheet\" href=\"" + c.urlFor(style) + "\">")
            // what has to be reordered, which no list of a single entity shows
            .page("stock", "Low stock", (c, page) -> page.content(lowStock(c)))
            .entity(Category.class, e -> e
                .labelPlural("Categories")
                .beforeDelete((c, category) -> {
                    var used = products.count(products.getCountQuery().where("categoryId", "=", category.getId()));
                    return used > 0 ? "Move the " + (used == 1 ? "product" : used + " products") + " of " + category.getName() + " to another category first." : null;
                }))
            .entity(Product.class, e -> e
                .slug("products")
                .pageSize(5)
                .help("sku", "Three capitals, a hyphen and four digits, like TEA-0042.")
                .help("active", "Only active products are shown in the storefront.")
                .section("Catalog", "name", "sku", "categoryId", "description", "photo")
                .section("Sales", "price", "stock", "active")
                // a SKU typed in lowercase is still the right one
                .prepare((c, product) -> {
                    if (product.getSku() != null) {
                        product.setSku(product.getSku().trim().toUpperCase(java.util.Locale.ROOT));
                    }
                })
                // the photo is kept on disk, and the edit page shows it
                .fileStore("photo", new ProductPhotos(photos))
                .showFile("photo", (c, product, url) -> {
                    var t = c.template("CrudShopPhoto");
                    t.setValueEncoded("src", url);
                    t.setValueEncoded("name", product.getName());
                    return CrudCell.html(t);
                })
                .rowLink("Storefront", (c, product) -> product.isActive() && product.getSku() != null
                    ? "https://example.com/products/" + StringUtils.encodeUrl(product.getSku()) : null)
                .column("price", (c, product, value) ->
                    CrudCell.html("<span class=\"shop-price\">&euro; " + StringUtils.encodeHtml(value) + "</span>"))
                .column("stock", (c, product, value) ->
                    product.getStock() == 0 ? CrudCell.badge("Sold out", "out") : CrudCell.text(value))
                // a rule about a change compares with what is stored
                .beforeUpdate((c, product) -> {
                    var stored = products.restore(product.getId());
                    var deactivated = stored.isActive() && !product.isActive();
                    return deactivated && product.getStock() > 0 ? "A product that still has stock can't be deactivated." : null;
                })
                .deletable((c, product) -> !product.isActive())
                // the storefront only forgets a product once it's really gone
                .afterDeleteCommit((c, product) -> audit.add("removed " + product.getSku() + " from the storefront"))
                .action("restock", "Restock", (c, product) -> {
                    product.setStock(product.getStock() + 10);
                    products.save(product);
                    return "10 more of " + product.getName() + " are in stock.";
                }, a -> a.visibleWhen((c, product) -> product.isActive())))
            .entity(Order.class, e -> e
                .slug("orders")
                .table("shop_order")
                .pageSize(5)
                .help("reference", "What the customer quotes when they call.")
                .column("status", (c, order, value) -> CrudCell.badge(value, order.getStatus()))
                .editable((c, order) -> !"shipped".equals(order.getStatus()))
                .afterAdd((c, order) -> audit.add("added " + order.getReference()))
                .afterDelete((c, order) -> audit.add("deleted " + order.getReference()))
                .deletable((c, order) -> "cancelled".equals(order.getStatus()))
                .action("pay", "Mark paid", (c, order) -> status(order, "paid", "has been paid"),
                    a -> a.visibleWhen((c, order) -> "new".equals(order.getStatus())))
                .action("ship", "Ship", (c, order) -> status(order, "shipped", "is on its way"),
                    a -> a.visibleWhen((c, order) -> "paid".equals(order.getStatus())).confirm())
                .action("cancel", "Cancel", (c, order) -> status(order, "cancelled", "has been cancelled"),
                    a -> a.visibleWhen((c, order) -> "new".equals(order.getStatus()) || "paid".equals(order.getStatus())).confirm()));

        group("/shop", new Router() {
            public void setup() {
                before(new CsrfProtected());
                group(admin);
            }
        });
    }

    private Template lowStock(Context c) {
        var low = products.restore(products.getRestoreQuery()
            .where("active", "=", true)
            .whereAnd("stock", "<", 5)
            .orderBy("stock"));
        var t = c.template("CrudShopStock");
        for (var product : low) {
            t.setValueEncoded("name", product.getName());
            t.setValue("stock", product.getStock());
            t.appendBlock("products", "product");
        }
        t.setBlock("lowStock", low.isEmpty() ? "lowStock:none" : "lowStock:some");
        return t;
    }

    // the demo starts from an empty database each time, so its photos can go
    // where the system keeps temporary files
    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("crud-shop-photos");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String status(Order order, String status, String outcome) {
        order.setStatus(status);
        orders.save(order);
        audit.add(status + " " + order.getReference());
        return "Order " + order.getReference() + " " + outcome + ".";
    }

    public void seed() {
        var tea = categories.save(category("Tea", "Loose leaf and bags."));
        var coffee = categories.save(category("Coffee", "Beans, roasted every Tuesday."));
        categories.save(category("Gifts", null));

        products.save(product("Earl Grey", "TEA-0001", tea, "6.50", 24, true));
        products.save(product("Sencha", "TEA-0002", tea, "9.00", 0, true));
        products.save(product("Lapsang Souchong", "TEA-0003", tea, "8.25", 7, true));
        products.save(product("Chai Blend", "TEA-0004", tea, "7.00", 0, false));
        products.save(product("House Espresso", "COF-0001", coffee, "11.00", 40, true));
        products.save(product("Ethiopia Guji", "COF-0002", coffee, "14.50", 12, true));
        products.save(product("Decaf Colombia", "COF-0003", coffee, "12.00", 3, true));

        var statuses = new String[]{"new", "paid", "shipped", "cancelled", "new", "paid", "new"};
        for (var i = 0; i < statuses.length; ++i) {
            var order = new Order();
            order.setReference("CS-" + (1001 + i));
            order.setCustomerEmail("customer" + (i + 1) + "@example.com");
            order.setTotal(new BigDecimal(20 + i * 7 + ".50"));
            order.setStatus(statuses[i]);
            order.setPlacedOn(Date.from(LocalDate.of(2026, 12, 1 + i).atStartOfDay(ZoneId.systemDefault()).toInstant()));
            orders.save(order);
        }
    }

    private static Category category(String name, String description) {
        var category = new Category();
        category.setName(name);
        category.setDescription(description);
        return category;
    }

    private static Product product(String name, String sku, int category, String price, int stock, boolean active) {
        var product = new Product();
        product.setName(name);
        product.setSku(sku);
        product.setCategoryId(category);
        product.setPrice(new BigDecimal(price));
        product.setStock(stock);
        product.setActive(active);
        return product;
    }

    public static void main(String[] args) {
        var site = new CrudShop();
        new Server().start(site);
        site.admin.install();
        site.seed();
    }
}
