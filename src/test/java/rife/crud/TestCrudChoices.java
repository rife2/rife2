/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.crud.exceptions.InvalidPropertyTypeException;
import rife.crud.exceptions.UnenteredPropertyException;
import rife.crud.exceptions.UnknownPropertyException;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;
import rifetestmodels.CrudArticle;

import java.text.DecimalFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudChoices {
    public static class Vendor extends MetaData {
        private int id_ = -1;
        private String code_ = null;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("code").notNull(true).unique(true).maxLength(20));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setCode(String code) { code_ = code; }
        public String getCode() { return code_; }
    }

    public static class Sale extends MetaData {
        private int id_ = -1;
        private String vendorCode_ = null;
        private String region_ = null;
        private int size_ = 0;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("vendorCode").notNull(true).maxLength(20).manyToOne(Vendor.class, "code"));
            addConstraint(new ConstrainedProperty("region").maxLength(20));
            addConstraint(new ConstrainedProperty("size").format(new DecimalFormat("#,##0")));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setVendorCode(String vendorCode) { vendorCode_ = vendorCode; }
        public String getVendorCode() { return vendorCode_; }
        public void setRegion(String region) { region_ = region; }
        public String getRegion() { return region_; }
        public void setSize(int size) { size_ = size; }
        public int getSize() { return size_; }
    }

    private final Datasource datasource_ = TestDatasources.H2;
    private final AtomicInteger asked_ = new AtomicInteger();
    private final Map<String, String> regions_ = new LinkedHashMap<>();
    private GenericQueryManager<Vendor> vendors_;
    private GenericQueryManager<Sale> sales_;
    private MockConversation conversation_;

    @BeforeEach
    void setup() {
        vendors_ = GenericQueryManagerFactory.instance(datasource_, Vendor.class);
        sales_ = GenericQueryManagerFactory.instance(datasource_, Sale.class);
        tearDown();
        vendors_.install();
        sales_.install();
        for (var code : new String[]{"acme", "zeta"}) {
            var vendor = new Vendor();
            vendor.setCode(code);
            vendors_.save(vendor);
        }
        regions_.put("w", "West");
        regions_.put("e", "East");
        conversation_ = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(Sale.class, e -> e
                    .choices("vendorCode", c -> {
                        asked_.incrementAndGet();
                        return Map.of("acme", "Acme Inc.", "nobody", "Nobody");
                    })
                    .choices("region", c -> regions_)
                    .choices("size", c -> Map.of("1500", "Large"))));
            }
        });
    }

    @AfterEach
    void tearDown() {
        for (var manager : new GenericQueryManager<?>[]{sales_, vendors_}) {
            try {
                manager.remove();
            } catch (Exception e) {
                // nothing to remove
            }
        }
    }

    private static MockRequest sale(String vendor, String region, String size) {
        return new MockRequest().method(RequestMethod.POST).parameter("vendorCode", vendor).parameter("region", region).parameter("size", size);
    }

    private int stored(String region) {
        var sale = new Sale();
        sale.setVendorCode("acme");
        sale.setRegion(region);
        sale.setSize(1500);
        return sales_.save(sale);
    }

    @Test
    void testTheChoicesAreOfferedAndShownByTheirLabels() {
        var add = conversation_.doRequest("/admin/sale/add").getText();
        assertTrue(add.contains("name=\"vendorCode\"><option value=\"\" selected>Choose&hellip;</option>"), add);
        assertTrue(add.contains("name=\"region\"><option value=\"\">None</option><option value=\"w\">West</option><option value=\"e\">East</option></select>"), add);
        assertTrue(add.contains("name=\"size\"><option value=\"\" selected>Choose&hellip;</option><option value=\"1500\">Large</option></select>"), add);

        assertEquals(302, conversation_.doRequest("/admin/sale/add", sale("acme", "", "1500")).getStatus());
        var added = sales_.restore().get(0);
        assertEquals("acme", added.getVendorCode());
        assertNull(added.getRegion());
        assertEquals(1500, added.getSize());

        stored("e");
        asked_.set(0);
        var list = conversation_.doRequest("/admin/sale").getText();
        assertEquals(1, asked_.get());
        assertTrue(list.contains(">Acme Inc.<"), list);
        assertTrue(list.contains(">East<"), list);
        assertTrue(list.contains(">Large<"), list);

        assertTrue(conversation_.doRequest("/admin/sale?crudSearch=east").getText().contains(">East<"));
        assertFalse(conversation_.doRequest("/admin/sale?crudSearch=west").getText().contains(">East<"));

        var edit = conversation_.doRequest("/admin/sale/edit/" + added.getId()).getText();
        assertTrue(edit.contains("<option value=\"1500\" selected>Large</option>"), edit);
    }

    @Test
    void testOnlyAChoiceCanBeSubmitted() {
        assertTrue(conversation_.doRequest("/admin/sale/add", sale("acme", "north", "1500")).getText().contains("Region has to be chosen."));
        assertTrue(conversation_.doRequest("/admin/sale/add", sale("acme", "w", "")).getText().contains("Size has to be chosen."));
        assertTrue(conversation_.doRequest("/admin/sale/add", sale("zeta", "w", "1500")).getText().contains("Vendor Code has to be chosen."));
        // offered, while the relationship knows there's no such vendor
        assertEquals(200, conversation_.doRequest("/admin/sale/add", sale("nobody", "w", "1500")).getStatus());
        assertEquals(200, conversation_.doRequest("/admin/sale/add", sale("", "w", "1500")).getStatus());
        // what a new instance starts with isn't a stored value
        assertEquals(200, conversation_.doRequest("/admin/sale/add", sale("acme", "null", "1500")).getStatus());
        assertEquals(200, conversation_.doRequest("/admin/sale/add", sale("acme", "w", "0")).getStatus());
        assertEquals(0, sales_.count());

        asked_.set(0);
        conversation_.doRequest("/admin/sale/add", sale("zeta", "w", "1500"));
        assertEquals(1, asked_.get());
    }

    @Test
    void testAStoredValueThatIsntOfferedAnymoreIsKept() {
        var id = stored("0");
        var edit = conversation_.doRequest("/admin/sale/edit/" + id).getText();
        assertTrue(edit.contains("<option value=\"0\" selected>0</option>"), edit);
        assertEquals(302, conversation_.doRequest("/admin/sale/edit/" + id, sale("acme", "0", "1500")).getStatus());
        assertEquals("0", sales_.restore(id).getRegion());

        var conflict = conversation_.doRequest("/admin/sale/edit/" + stored("w"), sale("acme", "e", "1500").parameter("crudBaseline", "old")).getText();
        assertTrue(conflict.contains("Now stored: West"), conflict);

        assertEquals(302, conversation_.doRequest("/admin/sale/edit/" + id, sale("acme", "", "1500")).getStatus());
        assertNull(sales_.restore(id).getRegion());
        assertEquals(200, conversation_.doRequest("/admin/sale/edit/" + id, sale("acme", "0", "1500")).getStatus());
    }

    @Test
    void testAStoredZeroThatIsntOfferedIsKept() {
        var sale = new Sale();
        sale.setVendorCode("acme");
        var id = sales_.save(sale);
        var edit = conversation_.doRequest("/admin/sale/edit/" + id).getText();
        assertTrue(edit.contains("name=\"size\"><option value=\"1500\">Large</option><option value=\"0\" selected>0</option></select>"), edit);
        assertEquals(302, conversation_.doRequest("/admin/sale/edit/" + id, sale("acme", "w", "0")).getStatus());
        assertEquals("w", sales_.restore(id).getRegion());
        // one that holds nothing doesn't accept the text of nothing
        assertEquals(302, conversation_.doRequest("/admin/sale/edit/" + id, sale("acme", "", "0")).getStatus());
        assertEquals(200, conversation_.doRequest("/admin/sale/edit/" + id, sale("acme", "null", "0")).getStatus());
    }

    @Test
    void testAnEmptyValueHasNoLabel() {
        regions_.put("null", "Nowhere");
        stored(null);
        var list = conversation_.doRequest("/admin/sale").getText();
        assertFalse(list.contains("Nowhere"), list);
    }

    @Test
    void testALongListOfValuesIsSplit() {
        var values = java.util.stream.IntStream.range(0, 2001).mapToObj(String::valueOf).toList();
        assertEquals(3, CrudBrowse.among("sku", values).split("sku IN \\(").length - 1);
        assertTrue(CrudBrowse.among("sku", values).endsWith(", 1999) OR sku IN (2000))"));
        assertEquals("(sku IN (1, 2))", CrudBrowse.among("sku", java.util.List.of("1", "2")));
        for (var value : values) {
            regions_.put(value, "Region " + value);
        }
        stored("2000");
        stored("w");
        var found = conversation_.doRequest("/admin/sale?crudSearch=region 2000").getText();
        assertTrue(found.contains(">Region 2000<"), found);
        assertFalse(found.contains(">West<"), found);
        // a value with a label is only found by that label, one without by itself
        regions_.put("zz", "North");
        stored("zz");
        stored("old");
        assertFalse(conversation_.doRequest("/admin/sale?crudSearch=zz").getText().contains(">North<"));
        assertTrue(conversation_.doRequest("/admin/sale?crudSearch=old").getText().contains(">old<"));
    }

    @Test
    void testChoicesThatCouldNeverBeOfferedAreRefused() {
        CrudChoices none = c -> Map.of();
        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.choices("nosuch", none)));
        assertThrows(InvalidPropertyTypeException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.choices("featured", none)));
        assertThrows(InvalidPropertyTypeException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.choices("status", none)));
        assertThrows(UnenteredPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.choices("id", none)));
    }
}
