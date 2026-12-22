/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

/**
 * Rewrites the key tables of the CRUD-Texts wiki page from the CRUD texts.
 * <p>Only what comes after the {@code MARKER} sentence is replaced, the rest
 * of the page is edited in the wiki itself.
 */
class CrudTextsWiki {
    static final String MARKER = "The keys below won't be renamed or removed without a note in the release.\n";

    static void update(Path bundle, Path wiki)
    throws IOException {
        var page = wiki.resolve("CRUD-Texts.md");
        var text = Files.readString(page);
        var marker = text.indexOf(MARKER);
        if (marker == -1 || marker != text.lastIndexOf(MARKER)) {
            throw new IllegalStateException(page + " has to have the sentence that the tables come after exactly once.");
        }
        Files.writeString(page, text.substring(0, marker) + MARKER + "\n" + tables(Files.readString(bundle)));
    }

    private static String tables(String bundle) {
        var sections = new ArrayList<String>();
        var blocks = bundle.strip().split("\n\\s*\n");
        // the first block is the comment about the file itself
        for (var i = 1; i < blocks.length; ++i) {
            if (!blocks[i].startsWith("#")) {
                throw new IllegalStateException("The block of '" + blocks[i].lines().findFirst().orElse("") + "' doesn't start with a comment.");
            }
            sections.add(section(blocks[i].split("\n")));
        }
        return String.join("\n", sections);
    }

    private static String section(String[] block) {
        var title = block[0].substring(1).strip().split(";", 2);
        var out = new StringBuilder("## ").append(prose(title[0])).append("\n\n");
        var note = new ArrayList<String>();
        if (title.length > 1) {
            note.add(title[1].strip());
        }
        var table = false;
        for (var i = 1; i < block.length; ++i) {
            var line = block[i];
            if (line.startsWith("#")) {
                if (table) {
                    out.append("\n");
                    table = false;
                }
                note.add(line.substring(1).strip());
                continue;
            }
            if (!note.isEmpty()) {
                out.append(sentence(String.join(" ", note))).append("\n\n");
                note.clear();
            }
            if (!table) {
                out.append("| Key | English text |\n|---|---|\n");
                table = true;
            }
            var entry = line.split("=", 2);
            out.append("| `").append(entry[0]).append("` | `")
                .append(entry[1].replace("\\u0020", " ").replace("|", "\\|")).append("` |\n");
        }
        return out.toString();
    }

    private static String prose(String text) {
        return (Character.toUpperCase(text.charAt(0)) + text.substring(1)).replaceAll("(\\{\\d})", "`$1`");
    }

    private static String sentence(String text) {
        return prose(text) + (text.endsWith(".") ? "" : ".");
    }
}
