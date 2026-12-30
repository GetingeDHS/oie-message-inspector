/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.shared;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class HL7TableData {

    private static final Logger logger = LogManager.getLogger(HL7TableData.class);
    private static volatile Map<String, String> tableNames = Collections.emptyMap();
    private static volatile Map<String, String> tableSinceVersions = Collections.emptyMap();
    private static volatile Map<String, List<InspectorParseResult.TableEntry>> tableValues = Collections.emptyMap();
    /** Tables whose codes the standard compares without regard to case (e.g. 0278: "Booked", "BOOKED"). */
    private static volatile Set<String> caseInsensitiveTables = Collections.emptySet();
    /** Further valid codes of tables that describe some of their codes by a rule (e.g. 0485: "TM30"). */
    private static volatile Map<String, Pattern> codePatterns = Collections.emptyMap();
    /** Trigger events by message type, over all HL7 versions. Types that any event may use are left out. */
    private static volatile Map<String, Set<String>> eventsByMessageType = Collections.emptyMap();

    static {
        loadTables();
    }

    private HL7TableData() {}

    private static void loadTables() {
        Map<String, String> names = new HashMap<>();
        Map<String, String> sinceVersions = new HashMap<>();
        Map<String, List<InspectorParseResult.TableEntry>> values = new HashMap<>();
        Set<String> caseInsensitive = new HashSet<>();
        Map<String, Pattern> patterns = new HashMap<>();
        Map<String, Set<String>> events = new HashMap<>();

        try {
            JsonNode root = readTableJson();
            if (root != null) {
                Iterator<Map.Entry<String, JsonNode>> tables = root.fields();
                while (tables.hasNext()) {
                    Map.Entry<String, JsonNode> entry = tables.next();
                    String tableId = entry.getKey();
                    if (tableId.startsWith("_")) continue;
                    JsonNode tableNode = entry.getValue();

                    String name = tableNode.has("name") ? tableNode.get("name").asText() : "";
                    names.put(tableId, name);

                    if (tableNode.has("since")) {
                        sinceVersions.put(tableId, tableNode.get("since").asText());
                    }

                    if (tableNode.path("caseInsensitive").asBoolean()) {
                        caseInsensitive.add(tableId);
                    }

                    if (tableNode.has("pattern")) {
                        patterns.put(tableId, Pattern.compile(tableNode.get("pattern").asText()));
                    }

                    List<InspectorParseResult.TableEntry> entries = new ArrayList<>();
                    if (tableNode.has("values")) {
                        for (JsonNode valueNode : tableNode.get("values")) {
                            String code = valueNode.has("code") ? valueNode.get("code").asText() : "";
                            String description = valueNode.has("description") ? valueNode.get("description").asText() : "";
                            InspectorParseResult.TableEntry te = new InspectorParseResult.TableEntry(code, description);
                            if (valueNode.has("status")) {
                                te.setStatus(valueNode.get("status").asText());
                            }
                            if (valueNode.has("deprecated")) {
                                te.setDeprecated(valueNode.get("deprecated").asText());
                            }
                            entries.add(te);
                            for (JsonNode event : valueNode.path("events")) {
                                events.computeIfAbsent(code, c -> new HashSet<>()).add(event.asText());
                            }
                        }
                    }
                    values.put(tableId, entries);
                }
                logger.info("Loaded {} HL7 tables", names.size());
            }
        } catch (Exception e) {
            logger.error("Failed to load HL7 tables: {}", e.getMessage(), e);
        }

        tableNames = Collections.unmodifiableMap(names);
        tableSinceVersions = Collections.unmodifiableMap(sinceVersions);
        tableValues = Collections.unmodifiableMap(values);
        caseInsensitiveTables = Collections.unmodifiableSet(caseInsensitive);
        codePatterns = Collections.unmodifiableMap(patterns);
        eventsByMessageType = Collections.unmodifiableMap(events);
    }

    private static JsonNode readTableJson() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        File externalFile = findExternalFile();
        if (externalFile != null && externalFile.exists()) {
            logger.info("Loading HL7 tables from: {}", externalFile.getAbsolutePath());
            return mapper.readTree(externalFile);
        }

        try (InputStream is = HL7TableData.class.getResourceAsStream("/hl7-tables.json")) {
            if (is != null) {
                logger.info("Loading HL7 tables from classpath resource");
                return mapper.readTree(is);
            }
        }

        logger.warn("No hl7-tables.json found on filesystem or classpath");
        return null;
    }

    private static File findExternalFile() {
        try {
            File jarFile = new File(HL7TableData.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return new File(jarFile.getParentFile(), "hl7-tables.json");
        } catch (Exception e) {
            logger.debug("Could not determine extension directory: {}", e.getMessage());
            return null;
        }
    }

    public static synchronized void reload() {
        loadTables();
    }

    public static String getTableName(String tableId) {
        return tableNames.get(tableId);
    }

    public static String getTableSince(String tableId) {
        return tableSinceVersions.get(tableId);
    }

    public static List<InspectorParseResult.TableEntry> getTableValues(String tableId) {
        List<InspectorParseResult.TableEntry> vals = tableValues.get(tableId);
        return vals != null ? vals : Collections.emptyList();
    }

    public static boolean isCaseInsensitive(String tableId) {
        return caseInsensitiveTables.contains(tableId);
    }

    public static boolean isValidCode(String tableId, String code) {
        boolean ignoreCase = isCaseInsensitive(tableId);
        for (InspectorParseResult.TableEntry entry : getTableValues(tableId)) {
            if (ignoreCase ? code.equalsIgnoreCase(entry.getCode()) : code.equals(entry.getCode())) return true;
        }
        Pattern pattern = codePatterns.get(tableId);
        return pattern != null && pattern.matcher(code).matches();
    }

    /** Whether the message type may carry the event; true if the standard does not say so for this type or event. */
    public static boolean isEventOfMessageType(String messageType, String event) {
        Set<String> events = eventsByMessageType.get(messageType);
        return events == null || events.contains(event) || getMessageTypesOfEvent(event).isEmpty();
    }

    public static Set<String> getMessageTypesOfEvent(String event) {
        Set<String> types = new TreeSet<>();
        eventsByMessageType.forEach((type, events) -> {
            if (events.contains(event)) types.add(type);
        });
        return types;
    }

    public static boolean hasTable(String tableId) {
        return tableValues.containsKey(tableId);
    }

    public static Map<String, String> getAllTableNames() {
        return tableNames;
    }
}
