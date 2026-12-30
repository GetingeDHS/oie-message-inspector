/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Checks hl7-segment-definitions.json and hl7-tables.json. */
class HL7ReferenceDataTest {

    /** Types without components, and "CM" and "-" (withdrawn), for which the standard has no general list. */
    private static final Set<String> TYPES_WITHOUT_COMPONENTS = Set.of(
            "ST", "NM", "ID", "IS", "DT", "TM", "TS", "SI", "FT", "TX", "DTM", "GTS", "SNM", "varies", "CM", "-", "");

    /** As printed in the standard; "-" stands for the withdrawn ROL segment of v2.9. */
    private static final Set<String> OPTIONALITIES = Set.of(
            "R", "RE", "O", "C", "B", "W", "X", "(B) R", "C(R/O)", "C(R/X)", "C(RE/X)", "-");

    /** Field definitions in which the HL7 database differs from the printed standard. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", value = {
            "2.1   | FT1 | 10 | TRANSACTION QUANTITY                      | O | NM     | null",
            "2.1   | FT1 | 11 | TRANSACTION AMOUNT - EXTENDED             | O | NM     | null",
            "2.2   | PV1 | 19 | Visit Number                              | O | NM     | null",
            "2.3   | PV1 | 2  | Patient Class                             | R | IS     | 0004",
            "2.3   | PV1 | 7  | Attending Doctor                          | O | XCN    | 0010",
            "2.6   | MSA | 6  | Error Condition                           | B | CE     | 0357",
            "2.7.1 | OBX | 3  | Observation Identifier                    | R | CWE    | null",
            "2.7.1 | OBX | 5  | Observation Value                         | C | varies | null",
            "2.8.1 | OBR | 5  | Priority                                  | W | -      | null",
            "2.8.1 | OBR | 6  | Requested Date/Time                       | W | -      | null",
            "2.8.1 | OBR | 14 | Specimen Received Date/Time               | W | -      | null",
            "2.8.1 | OBR | 15 | Specimen Source                           | W | -      | null",
            "2.8.1 | OBR | 27 | Quantity/Timing                           | W | -      | null",
            "2.8.1 | ORC | 7  | Quantity/Timing                           | W | -      | null",
            "2.8.1 | RF1 | 18 | Remaining Benefit Amount                  | O | MO     | null",
            "2.9   | OBR | 34 | Technician                                | W | NDL    | null",
            "2.9   | OM1 | 53 | Prior Results Instructions                | O | TX     | null"
    })
    void definesFieldsLikeThePrintedStandard(String version, String segment, int field,
                                             String name, String optionality, String type, String table) {
        HL7SegmentDefs.FieldDef def = HL7SegmentDefs.getFieldDef(version, segment, field);
        assertNotNull(def);
        assertEquals(name, def.name);
        assertEquals(optionality, def.optionality);
        assertEquals(type, def.dataType);
        assertEquals(table, def.tableId);
    }

    @Test
    void fieldDefinitionsAreClean() throws Exception {
        JsonNode definitions = read("hl7-segment-definitions.json");
        JsonNode components = definitions.get("_components");
        List<String> problems = new ArrayList<>();
        forEachField(definitions, (path, field) -> {
            String name = field.path("name").asText();
            String optionality = field.path("opt").asText();
            String type = field.path("type").asText();
            checkText(path, name, problems);
            if (!OPTIONALITIES.contains(optionality)) problems.add(path + " optionality '" + optionality + "'");
            if (!TYPES_WITHOUT_COMPONENTS.contains(type) && !components.has(type)) problems.add(path + " type '" + type + "'");
            checkTable(path, field, problems);
            // The name of RXO-8, RXE-8 ... was on six unrelated fields of v2.8.1
            if (name.equalsIgnoreCase("Deliver-To Location") && !path.contains("RX")) problems.add(path + " " + name);
        });
        assertEquals(List.of(), problems);
    }

    @Test
    void componentDefinitionsAreClean() throws Exception {
        List<String> problems = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> types = read("hl7-segment-definitions.json").get("_components").fields();
        while (types.hasNext()) {
            Map.Entry<String, JsonNode> type = types.next();
            for (JsonNode list : type.getValue().isArray() ? List.of(type.getValue()) : type.getValue()) {
                int expected = 1;
                for (JsonNode component : list) {
                    String path = type.getKey() + "." + component.path("seq").asInt();
                    String name = component.path("name").asText();
                    if (component.path("seq").asInt() != expected++) problems.add(path + " out of sequence");
                    checkText(path, name, problems);
                    if (name.matches(".*\\((ST|NM|ID|IS|HD|TS|DT)\\)")) problems.add(path + " " + name);
                    checkTable(path, component, problems);
                }
            }
        }
        assertEquals(List.of(), problems);
    }

    @Test
    void usesTheComponentsOfTheNearestVersion() {
        // CK is described from v2.3 to v2.4
        assertEquals(names("2.3", "CK"), names("2.2", "CK"));
        assertEquals(names("2.4", "CK"), names("2.9", "CK"));
        // TQ is described up to v2.6 and differs between the versions
        assertNotEquals(names("2.2", "TQ"), names("2.6", "TQ"));
        assertEquals(names("2.6", "TQ"), names("2.9", "TQ"));
        assertNull(HL7SegmentDefs.getComponentDefs("2.5", "NOPE"));
    }

    @Test
    void v22LocationsHaveTheComponentsOfTheStandard() {
        assertEquals(List.of("nurse unit", "room", "bed", "facility ID", "bed status"),
                names("2.2", HL7SegmentDefs.getFieldDef("2.2", "PV1", 3).dataType));
    }

    @Test
    void tablesAreClean() throws Exception {
        List<String> problems = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> tables = read("hl7-tables.json").fields();
        while (tables.hasNext()) {
            Map.Entry<String, JsonNode> table = tables.next();
            if (table.getKey().startsWith("_")) continue;
            checkText(table.getKey(), table.getValue().path("name").asText(), problems);
            if (table.getValue().path("values").isEmpty()) problems.add(table.getKey() + " has no values");
            Set<String> codes = new HashSet<>();
            for (JsonNode value : table.getValue().path("values")) {
                String code = value.path("code").asText();
                if (code.isEmpty() || !code.equals(code.strip()) || code.indexOf('\u00a0') >= 0 || code.indexOf('\u00c2') >= 0) {
                    problems.add(table.getKey() + " code '" + code + "'");
                }
                if (!codes.add(code)) problems.add(table.getKey() + " code '" + code + "' twice");
                String description = value.path("description").asText();
                if (description.isBlank()) problems.add(table.getKey() + " " + code + " has no description");
                if (code.contains("...") || description.matches("(?s).*(<p>|\\R|No suggested values).*")) {
                    problems.add(table.getKey() + " " + code + " '" + description + "'");
                }
            }
        }
        assertEquals(List.of(), problems);
    }

    @ParameterizedTest
    @CsvSource({
            "0001, Administrative Sex, F", "0005, Race, 2106-3", "0006, Religion, CAT", "0078, Interpretation Codes, HH",
            "0125, Value Type, NM", "0125, Value Type, CWE", "0278, Filler Status Codes, Booked", "0550, Body Parts, CHEST"
    })
    void hasTheCodesOfTheStandard(String table, String name, String code) {
        assertEquals(name, HL7TableData.getTableName(table));
        assertTrue(HL7TableData.getTableValues(table).stream().anyMatch(e -> code.equals(e.getCode())));
    }

    @ParameterizedTest
    @CsvSource({
            "0335, Q6H, true", "0335, 3ID, true", "0335, QX, false", "0485, TM30, true", "0485, TM, false", "0359, 7, true",
            "0418, 12, true", "0418, X, false", "0396, 99LAB, true", "0396, HL70005, true", "0278, BOOKED, true", "0001, m, false",
            "0211, JIS X 0208-1990, true", "0034, R, true"
    })
    void knowsCodesThatFollowARule(String table, String code, boolean valid) {
        assertEquals(valid, HL7TableData.isValidCode(table, code));
    }

    /** Where the chapter and the appendix of the standard disagree, the chapter counts. */
    @ParameterizedTest
    @CsvSource({
            "2.3, NK1, 11, Next of Kin/Associated Parties Job Code/Class", "2.3, GT1, 18, Guarantor Employer Phone Number",
            "2.3, PV2, 8, Expected Admit Date/Time", "2.4, GP2, 14, Pay Rate per Service Unit"
    })
    void usesTheNamesOfTheChapters(String version, String segment, int field, String name) {
        assertEquals(name, HL7SegmentDefs.getFieldDef(version, segment, field).name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0277", "0278", "0279", "0281", "0294"})
    void knowsCaseInsensitiveTables(String table) {
        assertTrue(HL7TableData.isCaseInsensitive(table));
        assertFalse(HL7TableData.isCaseInsensitive("0001"));
    }

    private static List<String> names(String version, String type) {
        return HL7SegmentDefs.getComponentDefs(version, type).stream().map(c -> c.name).collect(Collectors.toList());
    }

    private static void checkText(String path, String text, List<String> problems) {
        if (text.isBlank() || !text.equals(text.strip()) || text.contains("  ") || text.contains("??")
                || text.matches("(?s).*[\\u0080-\\u00a0\\u2018\\u2019\\ufffd].*")
                || text.chars().filter(c -> c == '(').count() != text.chars().filter(c -> c == ')').count()) {
            problems.add(path + " text '" + text + "'");
        }
    }

    /** Four digits, but not 9999, which only means "no table" in the HL7 database. */
    private static void checkTable(String path, JsonNode node, List<String> problems) {
        if (!node.has("table")) return;
        String table = node.get("table").asText();
        if (!table.matches("\\d{4}|IHE-.+") || "9999".equals(table)) problems.add(path + " table '" + table + "'");
    }

    private static void forEachField(JsonNode definitions, BiConsumer<String, JsonNode> action) {
        Iterator<Map.Entry<String, JsonNode>> versions = definitions.fields();
        while (versions.hasNext()) {
            Map.Entry<String, JsonNode> version = versions.next();
            if (version.getKey().startsWith("_") && !"_z".equals(version.getKey())) continue;
            Iterator<Map.Entry<String, JsonNode>> segments = version.getValue().fields();
            while (segments.hasNext()) {
                Map.Entry<String, JsonNode> segment = segments.next();
                Iterator<Map.Entry<String, JsonNode>> fields = segment.getValue().get("fields").fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> field = fields.next();
                    action.accept(version.getKey() + " " + segment.getKey() + "-" + field.getKey(), field.getValue());
                }
            }
        }
    }

    private static JsonNode read(String resource) throws Exception {
        try (InputStream in = HL7ReferenceDataTest.class.getResourceAsStream("/" + resource)) {
            return new ObjectMapper().readTree(in);
        }
    }
}
