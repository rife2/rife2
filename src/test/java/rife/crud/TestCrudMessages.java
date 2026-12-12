/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.Test;
import rife.template.TemplateFactory;
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;
import rife.validation.ValidationError;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudMessages {
    public static class Ruled extends MetaData {
        private int id_ = -1;
        private String code_ = "abc";
        private String nickname_ = "ok";
        private String email_ = "someone@example.com";
        private String site_ = "https://example.com";
        private String level_ = "low";
        private int rating_ = 3;
        private BigDecimal price_ = new BigDecimal("1.00");
        private Double ratio_ = 0.5;
        private String password_ = "secret";
        private String confirmation_ = "secret";
        private String word_ = "fine";

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("code").minLength(2).maxLength(4));
            addConstraint(new ConstrainedProperty("nickname").maxLength(1));
            addConstraint(new ConstrainedProperty("email").email(true));
            addConstraint(new ConstrainedProperty("site").url(true));
            addConstraint(new ConstrainedProperty("level").inList("low", "high"));
            addConstraint(new ConstrainedProperty("rating").rangeBegin(1).rangeEnd(5));
            addConstraint(new ConstrainedProperty("price").precision(5).scale(2));
            addConstraint(new ConstrainedProperty("confirmation").sameAs("password"));
            addConstraint(new ConstrainedProperty("word").notEqual("forbidden"));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setCode(String code) { code_ = code; }
        public String getCode() { return code_; }
        public void setNickname(String nickname) { nickname_ = nickname; }
        public String getNickname() { return nickname_; }
        public void setEmail(String email) { email_ = email; }
        public String getEmail() { return email_; }
        public void setSite(String site) { site_ = site; }
        public String getSite() { return site_; }
        public void setLevel(String level) { level_ = level; }
        public String getLevel() { return level_; }
        public void setRating(int rating) { rating_ = rating; }
        public int getRating() { return rating_; }
        public void setPrice(BigDecimal price) { price_ = price; }
        public BigDecimal getPrice() { return price_; }
        public void setRatio(Double ratio) { ratio_ = ratio; }
        public Double getRatio() { return ratio_; }
        public void setPassword(String password) { password_ = password; }
        public String getPassword() { return password_; }
        public void setConfirmation(String confirmation) { confirmation_ = confirmation; }
        public String getConfirmation() { return confirmation_; }
        public void setWord(String word) { word_ = word; }
        public String getWord() { return word_; }
    }

    private static CrudFormBuilder builder(CrudEntityOptions<Ruled> options) {
        return new CrudFormBuilder(new CrudEntity<>(Ruled.class, options), TemplateFactory.HTML.get("crud.fields"), false);
    }

    private static String errors(Ruled ruled) {
        return errors(ruled, new CrudEntityOptions<>());
    }

    private static String errors(Ruled ruled, CrudEntityOptions<Ruled> options) {
        ruled.resetValidation();
        ruled.validate();
        return builder(options).generateErrors(ruled);
    }

    @Test
    void testAMessageSaysWhatTheValueHasToBe() {
        var ruled = new Ruled();
        ruled.setCode("a");
        assertTrue(errors(ruled).contains("Code has to be between 2 and 4 characters long."));
        ruled.setCode("abc");

        ruled.setNickname("too long");
        assertTrue(errors(ruled).contains("Nickname can be at most 1 character long."));
        ruled.setNickname("x");

        ruled.setEmail("nope");
        assertTrue(errors(ruled).contains("Email has to be an email address."));
        ruled.setEmail("someone@example.com");

        ruled.setSite("nope");
        assertTrue(errors(ruled).contains("Site has to be a web address."));
        ruled.setSite("https://example.com");

        ruled.setLevel("medium");
        assertTrue(errors(ruled, new CrudEntityOptions<Ruled>().valueLabels("level", Map.of("low", "Low"))).contains("Level has to be one of Low, high."));
        ruled.setLevel("low");

        ruled.setRating(9);
        assertTrue(errors(ruled).contains("Rating has to be between 1 and 5."));
        ruled.setRating(3);

        ruled.setPrice(new BigDecimal("1000"));
        assertTrue(errors(ruled).contains("Price can have at most 3 digits before the decimal point and 2 digits after it."));
        ruled.setPrice(new BigDecimal("999.99"));
        assertEquals("", errors(ruled));

        ruled.setConfirmation("other");
        assertTrue(errors(ruled).contains("Confirmation has to be the same as Password."));
        ruled.setConfirmation("secret");

        ruled.setWord("forbidden");
        assertTrue(errors(ruled).contains("Word can't be forbidden."), errors(ruled));
    }

    @Test
    void testAValueThatCantBeConvertedIsExplainedByItsType() {
        var ruled = new Ruled();
        ruled.resetValidation();
        ruled.addValidationError(new ValidationError.NOT_NUMERIC("rating").erroneousValue("many"));
        assertTrue(builder(new CrudEntityOptions<>()).generateErrors(ruled).contains("Rating has to be a number."));
    }

    @Test
    void testTheSummaryFollowsTheForm() {
        var ruled = new Ruled();
        ruled.setWord("forbidden");
        ruled.setCode("a");
        ruled.setRating(9);
        var options = new CrudEntityOptions<Ruled>().section("Last", "code");
        var summary = errors(ruled, options);
        var word = summary.indexOf("Word");
        var rating = summary.indexOf("Rating");
        var code = summary.indexOf("Code");
        assertTrue(rating >= 0 && rating < word && word < code, summary);
    }

    @Test
    void testANumberFieldIsToldItsRangeAndSteps() {
        var fields = builder(new CrudEntityOptions<>()).generateFields(new Ruled());
        assertTrue(fields.contains("min=\"1\""), fields);
        assertTrue(fields.contains("max=\"5\""), fields);
        assertTrue(fields.contains("step=\"0.01\""), fields);
        assertTrue(fields.contains("step=\"any\""), fields);
        // the precision of a number counts digits, which a maximum length
        // of the text in its field would get wrong
        assertFalse(fields.contains("maxlength=\"5\""), fields);
    }

    public static class Named extends MetaData {
        private int id_ = -1;
        private String first_ = "Ada";
        private String last_ = "Lovelace";

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedBean().unique("first", "last"));
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setFirst(String first) { first_ = first; }
        public String getFirst() { return first_; }
        public void setLast(String last) { last_ = last; }
        public String getLast() { return last_; }
    }

    @Test
    void testAUniquenessOfSeveralPropertiesIsReportedOnce() {
        var builder = new CrudFormBuilder(new CrudEntity<>(Named.class, new CrudEntityOptions<>()), TemplateFactory.HTML.get("crud.fields"), false);
        var named = new Named();
        named.addValidationError(new ValidationError.UNIQUENESS("first"));
        named.addValidationError(new ValidationError.UNIQUENESS("last"));

        var summary = builder.generateErrors(named);
        var message = "First and Last are already taken together.";
        assertEquals(summary.indexOf(message), summary.lastIndexOf(message), summary);
        assertTrue(summary.contains(message), summary);
        // both fields still say why they're refused
        var fields = builder.generateFields(named);
        assertEquals(2, fields.split(java.util.regex.Pattern.quote(message), -1).length - 1, fields);

        // a property that is taken on its own is reported on its own
        named.resetValidation();
        named.addValidationError(new ValidationError.UNIQUENESS("first"));
        assertTrue(builder.generateErrors(named).contains("First is already taken."));
    }

    public static class Referring extends MetaData {
        private int id_ = -1;
        private Integer ownerId_ = null;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("ownerId").name("Owner").manyToOne("owner", "id"));
            addConstraint(new ConstrainedProperty("count").precision(3).minLength(2));
            addConstraint(new ConstrainedProperty("ownerCode").manyToOne("owner", "code"));
            addConstraint(new ConstrainedProperty("day").format(new java.text.SimpleDateFormat("yyyy-MM-dd")));
            addConstraint(new ConstrainedProperty("since").format(new java.text.SimpleDateFormat("EEEE 'the' d MMMM yyyy")));
            addConstraint(new ConstrainedProperty("opens").format(new java.text.SimpleDateFormat("HH 'h' mm")));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setOwnerId(Integer ownerId) { ownerId_ = ownerId; }
        public Integer getOwnerId() { return ownerId_; }
        public void setOwnerCode(String ownerCode) { }
        public String getOwnerCode() { return null; }
        public void setSince(java.util.Date since) { }
        public java.util.Date getSince() { return null; }
        public void setOpens(java.util.Date opens) { }
        public java.util.Date getOpens() { return null; }
        public void setDay(java.util.Date day) { }
        public java.util.Date getDay() { return null; }
        public void setCount(int count) { }
        public int getCount() { return 5; }
    }

    @Test
    void testAMessageAboutWhatIsntAPropertyOrARuleStillReads() {
        var builder = new CrudFormBuilder(new CrudEntity<>(Referring.class, new CrudEntityOptions<>()), TemplateFactory.HTML.get("crud.fields"), false);
        var referring = new Referring();
        // a rule of the bean that compares two properties reports under a
        // name of its own
        referring.addValidationError(new ValidationError.INVALID("period"));
        // the query manager reports a reference that leads nowhere
        referring.addValidationError(new ValidationError.INVALID("ownerId"));
        referring.addValidationError(new ValidationError.WRONG_LENGTH("count"));
        referring.addValidationError(new ValidationError.INVALID("ownerCode"));
        // a date and time whose format only keeps the date
        referring.addValidationError(new ValidationError.INVALID("day"));
        // any format that only keeps the date, or the time, quoted text aside
        referring.addValidationError(new ValidationError.INVALID("since"));
        referring.addValidationError(new ValidationError.INVALID("opens"));
        var summary = builder.generateErrors(referring);
        assertTrue(summary.contains("Period isn&#39;t valid.") || summary.contains("Period isn't valid."), summary);
        assertTrue(summary.contains("There&#39;s no Owner with that number.") || summary.contains("There's no Owner with that number."), summary);
        assertTrue(summary.contains("Count has to have between 2 and 3 digits."), summary);
        assertTrue(summary.contains("There&#39;s no Owner Code with that value.") || summary.contains("There's no Owner Code with that value."), summary);
        assertTrue(summary.contains("Day has to be a date."), summary);
        assertTrue(summary.contains("Since has to be a date."), summary);
        assertTrue(summary.contains("Opens has to be a time."), summary);
    }
}
