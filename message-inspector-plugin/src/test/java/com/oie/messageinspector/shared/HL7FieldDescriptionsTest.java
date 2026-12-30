/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class HL7FieldDescriptionsTest {

    private static final String[] SEGMENTS = {
            "MSH", "EVN", "PID", "PV1", "PV2", "NK1", "GT1", "IN1", "IN2", "AL1", "DG1", "PR1",
            "ORC", "OBR", "OBX", "NTE", "SPM", "TQ1", "SCH", "AIG", "AIL", "AIP", "AIS", "TXA", "STF"
    };

    private static final int MAX_FIELDS = 80;

    @ParameterizedTest
    @ValueSource(strings = {"2.7", "2.7.1", "2.8"})
    void describesTheRequestedField(String version) {
        assertStartsWith(version, "OBX", 5, "This field contains the value observed");
        assertStartsWith(version, "OBX", 6, "This field contains the units of measurement");
        assertStartsWith(version, "PV1", 1, "This field contains the number that identifies this transaction");
        assertStartsWith(version, "PV1", 2, "This field is used by systems to categorize patients by site");
        assertStartsWith(version, "PV1", 3, "This field contains the patient's initial assigned location");
        assertStartsWith(version, "STF", 3, "This field contains the staff person's name");
    }

    /** The HL7 database numbers the v2.7 and v2.7.1 field sections one too low (issue #18). */
    @ParameterizedTest
    @ValueSource(strings = {"2.7", "2.7.1"})
    void isNotShiftedAgainstNextVersion(String version) {
        List<String> shifted = new ArrayList<>();
        int same = 0;
        for (String segment : SEGMENTS) {
            for (int field = 1; field < MAX_FIELDS; field++) {
                String text = textOf(version, segment, field);
                if (text == null) continue;
                if (text.equals(textOf("2.8", segment, field))) {
                    same++;
                } else if (text.equals(textOf("2.8", segment, field + 1))) {
                    shifted.add(segment + "-" + field);
                }
            }
        }
        assertEquals(List.of(), shifted);
        assertTrue(same > 100, "Too few texts in common with v2.8: " + same);
    }

    /** Single segments the HL7 database numbers wrongly in other versions. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "2.5   | UB1 | 5  | This field contains the blood not replaced",
            "2.5.1 | UB1 | 5  | This field contains the blood not replaced",
            "2.5.1 | OBX | 23 | This field contains the name of the organization/service",
            "2.5.1 | OBX | 25 | This field contains the medical director",
            "2.6   | QRD | 1  | This field contains the date the query was generated",
            "2.6   | QRD | 4  | This field contains a unique identifier for the query",
            "2.6   | PV1 | 7  | This field contains the attending physician information",
            "2.8   | RXA | 5  | This field contains the identifier of the medical substance",
            "2.8.1 | RXA | 5  | This field contains the identifier of the medical substance",
            "2.8.2 | RXA | 5  | This field contains the identifier of the medical substance",
            "2.8.1 | ORC | 7  | Attention: The ORC-7 field was retained",
            "2.9   | CTR | 1  | The Contract Identifier is a unique code",
            "2.9   | PV1 | 7  | This field contains the attending physician information",
            "2.9   | PDC | 11 | This field contains the designation or description of the marketing basis",
            "2.9   | PDC | 12 | This field contains the shelf life of the product as labeled",
            "2.9   | PDC | 13 | This field contains the shelf life of the product expected",
            "2.9   | PDC | 14 | This field contains the date the product was first marketed",
            "2.9   | PDC | 15 | This field contains the date the product was last marketed",
            "2.5   | QRF | 10 | This field contains a numeric value used to establish"
    })
    void describesFieldsOfMisnumberedSegments(String version, String segment, int field, String expected) {
        assertStartsWith(version, segment, field, expected);
    }

    /** Segments share data elements (PID-7 and STF-6), but the standard describes each field on its own. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "2.6   | PID | 3  | This field contains the list of identifiers",
            "2.6   | PID | 7  | This field contains the patient's date and time of birth",
            "2.8   | PID | 17 | This field contains the patient's religion",
            "2.5   | OBR | 16 | This field identifies the provider who ordered the test",
            "2.8.1 | OBR | 4  | This field contains the identifier code for the requested observation",
            "2.9   | IAM | 21 | This field identifies the user that inactivated the record entry",
            "2.8   | UB2 | 9  | The value in this field may repeat up to two times"
    })
    void usesTheTextOfTheSegmentItself(String version, String segment, int field, String expected) {
        assertStartsWith(version, segment, field, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "2.3   | PID | 5  | 2.5 | This field contains the names of the patient",
            "2.4   | OBX | 5  | 2.5 | This field contains the value observed",
            "2.1   | PID | 1  | 2.5 | This field contains the number that identifies this transaction",
            "2.5   | QRD | 10 | 2.6 | This field contains the possible contents",
            "2.5.1 | BLG | 1  | 2.6 | This field specifies when to charge",
            "2.9   | ROL | 5  | 2.8.2 | This field contains the date/time when the role began"
    })
    void borrowsMissingTextsFromTheNearestVersion(String version, String segment, int field, String source, String expected) {
        assertStartsWith(version, segment, field, expected);
        assertEquals(source, HL7FieldDescriptions.find(version, segment, field).sourceVersion);
    }

    /** Fields the message version does not define, because they came later or were withdrawn. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "2.5 | PV1 | 53 | 2.7 | This field contains",
            "2.5 | PID | 40 | 2.7 | This field contains",
            "2.9 | QRD | 2  | 2.6 | This field refers to HL7 Table 0106"
    })
    void describesFieldsOfOtherVersions(String version, String segment, int field, String source, String expected) {
        assertNull(HL7SegmentDefs.getFieldDef(version, segment, field));
        assertStartsWith(version, segment, field, expected);
        assertEquals(source, HL7FieldDescriptions.find(version, segment, field).sourceVersion);
    }

    @ParameterizedTest
    @CsvSource({"2.5,PID,5", "2.7,PV1,1", "2.8,PID,5", "2.8,PID,11", "2.9,OBX,5"})
    void prefersTheTextOfTheVersionItself(String version, String segment, int field) {
        HL7FieldDescriptions.Description description = HL7FieldDescriptions.find(version, segment, field);
        assertNotNull(description);
        assertNull(description.sourceVersion);
    }

    /** The number was reused: v2.5.1 reserved OBX-21, v2.1 had the ethnic group in PID-10, v2.2 the priorities in OM4-14. The standard has no text for RFI-1. */
    @ParameterizedTest
    @CsvSource({"2.5.1,OBX,21", "2.1,PID,10", "2.2,OM4,14", "2.8,RFI,1"})
    void doesNotBorrowFromADifferentField(String version, String segment, int field) {
        assertNull(HL7FieldDescriptions.find(version, segment, field));
    }

    @Test
    void keepsTheParagraphsOfTheStandard() {
        String[] paragraphs = textOf("2.7", "PV1", 2).split("\n");
        assertEquals(3, paragraphs.length);
        assertTrue(paragraphs[1].startsWith("\"Commercial Account\" is used"), paragraphs[1]);
        assertTrue(paragraphs[2].startsWith("\"Not Applicable\" is used"), paragraphs[2]);
    }

    @Test
    void keepsListsNotesAndPlaceholders() {
        String identityUnknown = textOf("2.8", "PID", 31);
        assertTrue(identityUnknown.contains("\n\u2022 Y \u2013 the patient's/person's identity is unknown"), identityUnknown);
        String orderControl = textOf("2.7", "ORC", 1);
        assertEquals(3, orderControl.lines().filter(line -> line.startsWith("\u2022 ")).count(), orderControl);
        String setId = textOf("2.8", "PRB", 5);
        assertTrue(setId.contains("\nNote: "), setId);
        String testId = textOf("2.8", "OM1", 2);
        assertTrue(testId.contains("<ID code>^<service text name/description>"), testId);
    }

    /** The HL7 database appends paragraphs of a later chapter part to some pharmacy fields. */
    @ParameterizedTest
    @ValueSource(strings = {"2.7", "2.7.1", "2.8", "2.8.1", "2.8.2", "2.9"})
    void hasNoStrayParagraphs(String version) {
        assertEquals("This field identifies the amount of this component to be added to the specified amount of the base.",
                textOf(version, "RXC", 3));
    }

    @Test
    void hasNoBrokenCharacters() {
        List<String> broken = new ArrayList<>();
        for (String version : new String[] {"2.5", "2.5.1", "2.6", "2.7", "2.7.1", "2.8", "2.8.1", "2.8.2", "2.9"}) {
            for (String segment : SEGMENTS) {
                for (int field = 1; field < MAX_FIELDS; field++) {
                    String text = textOf(version, segment, field);
                    if (text != null && text.matches("(?s).*([\\x{80}-\\x{9f}\\x{fffd}]|[a-z]_s\\b).*")) {
                        broken.add(version + " " + segment + "-" + field);
                    }
                }
            }
        }
        assertEquals(List.of(), broken);
    }

    @Test
    void toleratesUnknownInput() {
        assertNull(HL7FieldDescriptions.find(null, "PID", 5));
        assertNull(HL7FieldDescriptions.find("2.5", null, 5));
        assertNull(HL7FieldDescriptions.find("", "PID", 5));
        assertNull(HL7FieldDescriptions.find("2.5", "ZZZ", 1));
        assertNotNull(HL7FieldDescriptions.find("2.5.2", "PID", 5));
    }

    private static String textOf(String version, String segment, int field) {
        HL7FieldDescriptions.Description description = HL7FieldDescriptions.find(version, segment, field);
        return description != null ? description.text : null;
    }

    private static void assertStartsWith(String version, String segment, int field, String expected) {
        String text = textOf(version, segment, field);
        String name = version + " " + segment + "-" + field;
        assertNotNull(text, name);
        assertTrue(text.startsWith(expected), name + ": " + text);
    }
}
