/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.oie.messageinspector.shared.InspectorParseResult;
import com.oie.messageinspector.shared.InspectorParseResult.TreeNode;

class InspectorParseEngineTest {

    private static final String PID = "PID|1||4711^^^HOSP^PI||Doe^John||19700101|M";

    @Test
    void countsTheFieldSeparatorAsFirstFieldOfAllHeaderSegments() throws Exception {
        InspectorParseResult result = InspectorParseEngine.parse(
                "FHS|^~\\&|LAB|HOSPITAL|||20260101120000||FILE|COMMENT|F1\r"
                + "BHS|^~\\&|LAB|HOSPITAL|||20260101120000||BATCH|COMMENT|B1\r"
                + header("2.5", "ADT^A01^ADT_A01") + "\r" + PID + "\rBTS|1\rFTS|1");
        for (String segment : new String[] {"FHS", "BHS", "MSH"}) {
            assertEquals("^~\\&", node(result, segment + ".2").getValue());
            assertEquals("LAB", node(result, segment + ".3").getValue());
            assertNull(node(result, segment + ".1"));
        }
        assertEquals("Batch Sending Application", node(result, "BHS.3").getName());
        assertEquals("F1", node(result, "FHS.11").getValue());
        assertEquals("File Control ID", node(result, "FHS.11").getName());
        assertEquals("1", node(result, "BTS.1").getValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.7", "2.7^DEU", "2.7^DEU&Germany&ISO3166"})
    void readsTheVersionFromTheFirstComponent(String version) throws Exception {
        InspectorParseResult result = parse(version, "ADT^A01^ADT_A01", PID, "PV1|1|I");
        assertEquals("2.7", result.getVersion());
        assertEquals("Patient Class", node(result, "PV1.2").getName());
    }

    /** HAPI does not know v2.9, so the version is read from the message. */
    @ParameterizedTest
    @ValueSource(strings = {"2.9", "2.9^DEU"})
    void readsVersionsThatHapiDoesNotKnow(String version) throws Exception {
        InspectorParseResult result = parse(version, "ADT^A01^ADT_A01", PID, "PV1|1|I");
        assertEquals("2.9", result.getVersion());
        assertEquals("Patient Class", node(result, "PV1.2").getName());
    }

    @Test
    void readsVersionAndTypeOfBatchesFromTheFirstMessage() throws Exception {
        InspectorParseResult result = InspectorParseEngine.parse("BHS|^~\\&|LAB\r" + header("2.8", "ADT^A01^ADT_A01") + "\r" + PID + "\rBTS|1");
        assertEquals("2.8", result.getVersion());
        assertEquals("ADT^A01^ADT_A01", result.getMessageType());
    }

    @Test
    void keepsTheEncodingCharactersTogether() throws Exception {
        TreeNode encoding = node(parse("2.5", "ADT^A01^ADT_A01", PID), "MSH.2");
        assertEquals("^~\\&", encoding.getValue());
        assertNull(encoding.getChildren());
    }

    /** The table belongs to the first component, so a value without components has to show it. */
    @ParameterizedTest
    @ValueSource(strings = {"2.3.1", "2.5", "2.8", "2.9"})
    void showsTheTableOfTheFirstComponent(String version) throws Exception {
        InspectorParseResult result = parse(version, "ADT^A01^ADT_A01", PID);
        if (!"2.9".equals(version)) assertEquals("0104", node(result, "MSH.12").getTableId());
        assertEquals("0103", node(result, "MSH.11").getTableId());
        TreeNode mode = node(InspectorParseEngine.parse(header(version, "ADT^A01^ADT_A01").replace("|P|", "|P^T|") + "\r" + PID), "MSH.11");
        assertNull(mode.getTableId());
        assertEquals("0103", mode.getChildren().get(0).getTableId());
    }

    @Test
    void namesFieldsAndSubcomponents() throws Exception {
        InspectorParseResult result = parse("2.8", "ADT^A01^ADT_A01",
                "PID|1||4711^^^HOSP&1.2.3&ISO^PI||Doe&van^John||19700101|M|||Main Street 1&Main Street&1^^Town",
                "PV1|1|I|||||^Smith^^^^^^^^^^^^^^^^^^^^DE&Germany&ISO3166");
        assertEquals("Assigning Authority", node(result, "PID.3.4").getName());
        assertEquals("Universal ID", node(result, "PID.3.4.2").getName());
        assertEquals("Surname", node(result, "PID.5.1.1").getName());
        assertEquals("Street Name", node(result, "PID.11.1.2").getName());
        assertEquals("CWE", node(result, "PV1.7.22").getDataType());
        assertEquals("Text", node(result, "PV1.7.22.2").getName());
    }

    /** A field that the definitions give no table must not get one guessed from its name. */
    @Test
    void showsNoTableForFieldsWithoutTable() throws Exception {
        InspectorParseResult result = parse("2.5", "ORU^R01^ORU_R01", PID,
                "OBR|1||F1|GLU^Glucose^L|||20260101", "OBX|1|NM|GLU^Glucose^L||5.4|mmol/l^^UCUM|3.9-5.6|N|||F");
        for (String path : new String[] {"PID.5", "PID.3", "OBR.3", "OBR.4", "OBX.3", "OBX.5", "OBX.6", "OBX.7"}) {
            assertNull(node(result, path).getTableId(), path);
        }
        assertNull(node(result, "MSH.2").getTableId());
        assertNull(node(parse("2.5", "ADT^A01^ADT_A01", PID, "PV1|1|I", "OBX|1|NM|GLU^Glucose^L||5.4|mmol/l^^UCUM"), "OBX.5").getTableId());
        assertNull(node(parse("2.5", "ADT^A01^ADT_A01", PID, "PV1|1|I", "OBX|1|NM|GLU^Glucose^L||5.4|mmol/l^^UCUM"), "OBX.6").getTableId());
        assertEquals("0078", node(result, "OBX.8").getTableId());
        assertEquals("0125", node(result, "OBX.2").getTableId());
        assertEquals(List.of(), tableWarnings(result));
    }

    @Test
    void checksCodesAgainstTheTables() throws Exception {
        assertEquals(List.of("OBX.2", "OBX.8"), tableWarnings(parse("2.5", "ORU^R01^ORU_R01", PID,
                "OBR|1||F1|GLU^Glucose^L|||20260101", "OBX|1|QQ|GLU^Glucose^L||5.4|||QQ|||F")));
        assertEquals(List.of(), tableWarnings(parse("2.5", "ADT^A01^ADT_A01",
                "PID|1||4711^^^HOSP^PI||Doe^John||19700101|M||2106-3^White^HL70005", "PV1|1|I")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Booked", "BOOKED"})
    void ignoresTheCaseWhereTheStandardDoes(String status) throws Exception {
        String sch = "SCH|A1|A1|||||||||||||||1||||1|||||" + status;
        InspectorParseResult result = parse("2.5", "SIU^S12^SIU_S12", sch, PID);
        assertEquals("0278", node(result, "SCH.25").getTableId());
        assertEquals(Boolean.TRUE, node(result, "SCH.25").getTableCaseInsensitive());
        assertTrue(tableWarnings(result).isEmpty(), () -> tableWarnings(result).toString());
        assertEquals(List.of("PID.8"), tableWarnings(parse("2.5", "ADT^A01^ADT_A01", PID.replace("|M", "|m"), "PV1|1|I")));
    }

    /** Some tables describe part of their codes by a rule, e.g. "2 and higher" or TM followed by minutes. */
    @Test
    void acceptsCodesThatFollowARule() throws Exception {
        String dg1 = "DG1|1||I10^Hypertension^I10|||A|||||||||";
        assertEquals(List.of(), tableWarnings(parse("2.5", "ADT^A01^ADT_A01", PID, "PV1|1|I", dg1 + "5")));
        assertEquals(List.of("DG1.15"), tableWarnings(parse("2.5", "ADT^A01^ADT_A01", PID, "PV1|1|I", dg1 + "X")));
        assertEquals(List.of(), tableWarnings(parse("2.5", "ORM^O01^ORM_O01", PID, "ORC|NW|1", "TQ1|1||||||||TM30")));
        assertEquals(List.of("TQ1.9"), tableWarnings(parse("2.5", "ORM^O01^ORM_O01", PID, "ORC|NW|1", "TQ1|1||||||||TM")));
    }

    /** The table belongs to the first component of the field, not to the field itself. */
    @ParameterizedTest
    @ValueSource(strings = {"2.1", "2.2", "2.3", "2.3.1", "2.4", "2.5", "2.5.1", "2.6", "2.7", "2.7.1", "2.8", "2.8.1", "2.8.2", "2.9"})
    void checksTheProcessingId(String version) throws Exception {
        String message = header(version, "ADT^A01") + "\r" + PID + "\rPV1|1|I";
        assertEquals(List.of(), tableWarnings(InspectorParseEngine.parse(message)));
        assertEquals(List.of("MSH.11"), tableWarnings(InspectorParseEngine.parse(message.replace("|P|", "|X|"))));
        assertEquals(List.of("MSH.11"), tableWarnings(InspectorParseEngine.parse(message.replace("|P|", "|X^T|"))));
        assertEquals(List.of(), tableWarnings(InspectorParseEngine.parse(message.replace("|P|", "|P^T|"))));
    }

    @Test
    void checksTheFirstComponentOfCompositeFields() throws Exception {
        assertEquals(List.of("MSH.9"), tableWarnings(parse("2.5", "QQQ^A01^ADT_A01", PID, "PV1|1|I")));
        assertEquals(List.of(), tableWarnings(parse("2.5", "ZAB^Z01^ZAB_Z01", "EVN|Z01|20260101", PID)));
        String obr = "OBR|1||F1|GLU^Glucose^L|||||||||||";
        assertEquals(List.of(), tableWarnings(parse("2.4", "ORU^R01", PID, obr + "SER&Serum&HL70070^^^Arm")));
        assertEquals(List.of("OBR.15"), tableWarnings(parse("2.4", "ORU^R01", PID, obr + "QQQ&Serum&HL70070^^^Arm")));
        assertEquals(List.of(), tableWarnings(parse("2.4", "ORU^R01", PID, obr + "QQQ&Serum&L^^^Arm")));
        assertEquals(List.of("PID.16"), tableWarnings(parse("2.4", "ADT^A01^ADT_A01", PID + "||||||||QQ", "PV1|1|I")));
    }

    /** PID-5 has table 0200 (name type), which is the seventh component, not the family name. */
    @Test
    void showsNoTableOnNamesAndNumbers() throws Exception {
        InspectorParseResult result = parse("2.8", "ADT^A40^ADT_A39", PID, "MRG|4712^^^HOSP^PI");
        assertEquals("0200", node(result, "PID.5").getTableId());
        assertNull(node(result, "PID.5.1").getTableId());
        assertNull(node(result, "MRG.1.1").getTableId());
        assertEquals(List.of(), tableWarnings(result));
    }

    /** "" deletes the stored value: it is no code, has no length and no components. */
    @Test
    void acceptsTheNullValueEverywhere() throws Exception {
        InspectorParseResult result = parse("2.7", "ADT^A08^ADT_A01",
                "PID|1||4711^^^HOSP^PI||Doe^John||\"\"|\"\"||\"\"|\"\"||||||\"\"|\"\"", "PV1|1|\"\"|\"\"|\"\"");
        assertEquals("\"\"", node(result, "PID.8").getValue());
        assertEquals("0001", node(result, "PID.8").getTableId());
        assertEquals(List.of(), result.getValidation().getIssues().stream()
                .filter(i -> i.getPath().matches("(PID|PV1)\\..*"))
                .map(InspectorParseResult.ValidationIssue::getMessage).collect(Collectors.toList()));
        assertEquals(List.of("PV1.2"), tableWarnings(parse("2.5", "ADT^A01^ADT_A01", PID, "PV1|1|\"")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.1", "2.2", "2.3", "2.3.1", "2.4", "2.5", "2.5.1", "2.6", "2.7", "2.7.1", "2.8", "2.8.1", "2.8.2", "2.9"})
    void checksTheTriggerEvent(String version) throws Exception {
        assertEquals(List.of(), messageTypeWarnings(version, "SIU^S12"));
        assertEquals(List.of("MSH.9.2: Value 'S99' not found in Table 0003 (Event Type)"), messageTypeWarnings(version, "SIU^S99"));
        assertEquals(List.of("MSH.9.2: Event 'T01' does not belong to message type SIU, but to MDM"), messageTypeWarnings(version, "SIU^T01"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SIU^S12^SIU_S12", "SIU^S26^SIU_S12", "MDM^T01^MDM_T01", "ORU^R01^ORU_R01", "ADT", "ADT^A04^ADT_A01",
            "ADT^A04^ADT_A04", "ADT^A31^ADT_A05", "ACK", "ACK^T01^ACK", "ACK^S12", "MCF^Q02", "ACK^K42^ACK", "SSU^U03^SSU", "TCR^U11^TCU", "MFR^M15^MFR_M01",
            "SLS^S28^SLR_S28", "CCR^I16^CCR_I16", "MFN^M19^MFN_M19", "MFN^M14^MFN_Z99", "EHC^E30",
            "QBP^Q22^QBP_Q21", "QBP^Q42^QBP_Q13", "RSP^K61^RSP_K61", "RTB^K42^RTB_K13", "QSX^J99^QSX_J01",
            "ADT^Z01^ADT_Z01", "ZZZ^A01", "ZZZ^Z01^ZZZ_Z01", "SIU^S12~SIU^S13", "ORU^\"\""})
    void acceptsMessageTypesOfTheStandardAndLocalOnes(String type) throws Exception {
        assertEquals(List.of(), messageTypeWarnings("2.8", type));
    }

    @Test
    void reportsEventsAndStructuresThatDoNotExist() throws Exception {
        assertEquals(List.of("MSH.9.2: Value 'S99' not found in Table 0003 (Event Type)",
                "MSH.9.3: Value 'SIU_S99' not found in Table 0354 (Message Structure)"), messageTypeWarnings("2.5", "SIU^S99^SIU_S99"));
        assertEquals(List.of("MSH.9.2: Value 'S99' not found in Table 0003 (Event Type)"), messageTypeWarnings("2.5", "ACK^S99^ACK"));
        assertEquals(List.of("MSH.9.3: Value 'SIU_S13' not found in Table 0354 (Message Structure)"), messageTypeWarnings("2.5", "SIU^S12^SIU_S13"));
        assertEquals(List.of("MSH.9.2: Event 'T01' does not belong to message type QBP, but to MDM"), messageTypeWarnings("2.5", "QBP^T01"));
        assertEquals(List.of("MSH.9: Value 'XYZ' not found in Table 0076 (Message Type)"), messageTypeWarnings("2.5", "XYZ^A01"));
    }

    private static List<String> messageTypeWarnings(String version, String type) throws Exception {
        return parse(version, type, PID).getValidation().getIssues().stream()
                .filter(i -> i.getPath().startsWith("MSH.9") && !i.getMessage().startsWith("Required component"))
                .map(i -> i.getPath() + ": " + i.getMessage())
                .collect(Collectors.toList());
    }

    private static String header(String version, String type) {
        return "MSH|^~\\&|LAB|HOSPITAL|OIE|HOSPITAL|20260101120000||" + type + "|1|P|" + version;
    }

    private static InspectorParseResult parse(String version, String type, String... segments) throws Exception {
        return InspectorParseEngine.parse(header(version, type) + "\r" + String.join("\r", segments));
    }

    private static List<String> tableWarnings(InspectorParseResult result) {
        return result.getValidation().getIssues().stream()
                .filter(i -> i.getMessage().contains("not found in Table"))
                .map(InspectorParseResult.ValidationIssue::getPath)
                .collect(Collectors.toList());
    }

    private static TreeNode node(InspectorParseResult result, String path) {
        assertNotNull(result.getTree());
        return find(result.getTree(), path);
    }

    private static TreeNode find(List<TreeNode> nodes, String path) {
        for (TreeNode node : nodes) {
            if (path.equals(node.getPath())) return node;
            TreeNode child = node.getChildren() != null ? find(node.getChildren(), path) : null;
            if (child != null) return child;
        }
        return null;
    }
}
