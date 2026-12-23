/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples;

import rife.authentication.credentialsmanagers.RoleUserAttributes;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.elements.AuthConfig;
import rife.authentication.elements.TokenAuthenticated;
import rife.authentication.sessionvalidators.MemorySessionValidator;
import rife.authentication.tokenmanagers.MemoryTokens;
import rife.engine.Router;
import rife.engine.Server;
import rife.engine.Site;
import rife.json.Json;
import rife.mcp.McpCall;
import rife.mcp.McpElement;
import rife.mcp.McpResult;
import rife.mcp.McpServer;
import rife.mcp.McpToolException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The expenses of each user, which AI models can use with a token.
 */
public class HelloMcp extends Site {
    record Expense(long id, String user, LocalDate day, BigDecimal amount, String what) {
    }

    final MemorySessionValidator validator = new MemorySessionValidator();
    final MemoryTokens tokens = new MemoryTokens();
    final AuthConfig config = new AuthConfig(validator);

    final List<Expense> expenses = new CopyOnWriteArrayList<>();
    final AtomicLong ids = new AtomicLong();

    final McpServer mcp = new McpServer("expenses", "1.0")
        .instructions("Keeps the expenses of the user, all amounts are in euro.")
        .tool("add_expense", t -> t
            .description("Adds an expense")
            .input(Json.parseObject("""
                {"type": "object", "required": ["day", "amount", "what"], "additionalProperties": false,
                 "properties": {
                   "day": {"type": "string", "description": "Like 2026-12-24"},
                   "amount": {"type": "string", "pattern": "^\\\\d{1,6}\\\\.\\\\d\\\\d$", "description": "Like 12.50"},
                   "what": {"type": "string", "minLength": 1, "maxLength": 100}}}"""))
            .destructive(false)
            .handler(call -> {
                // the amount is a text, since numbers in JSON aren't exact
                var arguments = call.arguments();
                var expense = new Expense(ids.incrementAndGet(), user(call), arguments.getLocalDate("day"),
                    new BigDecimal(arguments.getString("amount")), arguments.getString("what"));
                expenses.add(expense);
                return McpResult.json(json(expense));
            }))
        .tool("find_expenses", t -> t
            .description("Lists the expenses with their total, all of them without a text")
            .input(Json.parseObject("""
                {"type": "object", "additionalProperties": false,
                 "properties": {"text": {"type": "string", "description": "A part of what it was for"}}}"""))
            .readOnly(true)
            .handler(call -> {
                var text = call.arguments().getString("text", "").toLowerCase();
                var found = expenses.stream()
                    .filter(e -> e.user().equals(user(call)) && e.what().toLowerCase().contains(text))
                    .toList();
                return McpResult.json(Map.of(
                    "total", found.stream().map(Expense::amount).reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString(),
                    "expenses", found.stream().map(HelloMcp::json).toList()));
            }))
        .tool("remove_expense", t -> t
            .description("Removes an expense")
            .input(Json.parseObject("""
                {"type": "object", "required": ["id"], "additionalProperties": false,
                 "properties": {"id": {"type": "integer"}}}"""))
            .handler(call -> {
                var id = call.arguments().getLong("id");
                // somebody else's expense doesn't seem to exist
                if (!expenses.removeIf(e -> e.id() == id && e.user().equals(user(call)))) {
                    throw new McpToolException("There's no expense " + id + ", find_expenses gives the ids.");
                }
                return McpResult.text("Expense " + id + " is removed.");
            }));

    String user(McpCall call) {
        return config.identityAttribute(McpElement.context(call)).getLogin();
    }

    static Map<String, Object> json(Expense expense) {
        return Map.of("id", expense.id(), "day", expense.day(), "amount", expense.amount().toPlainString(), "what", expense.what());
    }

    public void setup() {
        group(new Router() {
            public void setup() {
                before(new TokenAuthenticated(config, tokens));
                route("/mcp", new McpElement(mcp));
            }
        });

        validator.getCredentialsManager()
            .addUser("testUser1", new RoleUserAttributes().password("testPassword1"))
            .addUser("testUser2", new RoleUserAttributes().password("testPassword2"));
    }

    // a real site has a page where a user creates tokens
    String createToken(String login) {
        return tokens.createToken(new RoleUserIdentity(login, validator.getCredentialsManager().getAttributes(login)), "example", Duration.ofDays(1));
    }

    public static void main(String[] args) {
        var site = new HelloMcp();
        new Server().start(site);
        System.out.println("claude mcp add --transport http expenses http://localhost:8080/mcp --header \"Authorization: Bearer " + site.createToken("testUser1") + "\"");
    }
}
