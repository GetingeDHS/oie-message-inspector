/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.anonymization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.oie.messageinspector.shared.AnonymizationProfile;
import com.oie.messageinspector.shared.AnonymizationProfile.Action;
import com.oie.messageinspector.shared.AnonymizationProfile.FieldRule;

class HL7AnonymizerTest {

    private static final String MSG = String.join("\r",
            "MSH|^~\\&|KIS|KH|OIE|KH|20261216103000||ADT^A08^ADT_A01|MSG0001|P|2.5|||AL|NE||8859/1",
            seg("EVN", 1, "A08", 2, "20261216103000", 5, "4711^Schmidt^Klara^^^^^^KH"),
            seg("PID", 1, "1", 3, "123456^^^KH^PI~A123456789^^^GKV^NIIP", 5, "Müller^Hans^Peter^^Dr.^^L",
                    7, "19650312", 8, "M", 11, "Hauptstr. 5^^Berlin^BE^10115^DE^H",
                    13, "030123456^PRN^PH^^^030^123456~^NET^Internet^hans.mueller@mail.de",
                    18, "778899^^^KH^AN", 23, "Hamburg", 40, "^PRN^CP^^49^170^1234567"),
            seg("NK1", 1, "1", 2, "Müller^Erika^^^^^L", 3, "SPO^Spouse^HL70063",
                    4, "Hauptstr. 5^^Berlin^^10115^DE", 5, "030123456"),
            seg("PV1", 1, "1", 2, "I", 3, "STA1^101^1^KH", 7, "1234^Weber^Thomas^^^Dr.", 19, "778899^^^KH^VN"),
            seg("MRG", 1, "654321^^^KH^PI", 3, "778800^^^KH^AN"),
            seg("IN1", 1, "1", 2, "AOK^AOK Bayern", 3, "108310400^^^^NIIP", 4, "AOK Bayern",
                    5, "Carl-Wery-Str. 28^^München^^81739^DE", 16, "Müller^Hans^^^^^L", 17, "01",
                    18, "19650312", 19, "Hauptstr. 5^^Berlin^^10115^DE", 36, "A123456789"),
            seg("NTE", 1, "1", 2, "P", 3, "Patient wünscht Rückruf von Frau Müller unter 0170 1234567"),
            seg("OBX", 1, "1", 2, "NM", 3, "GLU^Glucose", 5, "98", 6, "mg/dl", 7, "70-110", 8, "N", 11, "F"),
            seg("OBX", 1, "2", 2, "TX", 3, "BEF^Befund", 5, "Patient Hans Müller, geb. 12.03.1965", 11, "F"),
            seg("OBX", 1, "3", 2, "ED", 3, "PDF^Arztbrief", 5, "^application^pdf^Base64^JVBERi0xLjQK", 11, "F"),
            seg("ZXY", 1, "1", 2, "Geheim"));

    /** Builds a segment from (field number, value) pairs. */
    private static String seg(String name, Object... fieldValuePairs) {
        int max = 0;
        for (int i = 0; i < fieldValuePairs.length; i += 2) max = Math.max(max, (Integer) fieldValuePairs[i]);
        String[] fields = new String[max + 1];
        Arrays.fill(fields, "");
        fields[0] = name;
        for (int i = 0; i < fieldValuePairs.length; i += 2) {
            fields[(Integer) fieldValuePairs[i]] = (String) fieldValuePairs[i + 1];
        }
        return String.join("|", fields);
    }

    private static List<String> segments(String message) {
        return Arrays.asList(message.split("\r", -1));
    }

    private static String field(String message, String segment, int field) {
        return field(message, segment, 1, field);
    }

    private static String field(String message, String segment, int occurrence, int field) {
        int seen = 0;
        for (String s : segments(message)) {
            if (!s.startsWith(segment + "|")) continue;
            if (++seen != occurrence) continue;
            String[] parts = s.split(Pattern.quote("|"), -1);
            int idx = segment.equals("MSH") ? field - 1 : field;
            return idx < parts.length ? parts[idx] : "";
        }
        throw new AssertionError("Segment not found: " + segment);
    }

    private static HL7Anonymizer.Result run(String message) {
        return HL7Anonymizer.anonymize(message, AnonymizationProfiles.defaultProfile());
    }

    @Test
    void keepsStructureAndLineEndings() {
        HL7Anonymizer.Result r = run(MSG);
        List<String> before = segments(MSG);
        List<String> after = segments(r.getMessage());
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            assertEquals(before.get(i).substring(0, 3), after.get(i).substring(0, 3));
        }
        assertEquals(field(MSG, "MSH", 2), field(r.getMessage(), "MSH", 2));
        assertEquals(field(MSG, "MSH", 10), field(r.getMessage(), "MSH", 10));
        assertTrue(r.getReplacedValues() > 0);

        String crlf = MSG.replace("\r", "\r\n") + "\r\n";
        String out = run(crlf).getMessage();
        assertTrue(out.endsWith("\r\n"));
        assertEquals(segments(MSG).size(), out.split("\r\n").length);
    }

    @Test
    void replacesPatientIdentity() {
        String out = run(MSG).getMessage();

        String name = field(out, "PID", 5);
        assertFalse(name.contains("Müller"));
        assertFalse(name.contains("Hans"));
        assertTrue(name.endsWith("^^Dr.^^L"), "suffix, prefix and name type stay: " + name);

        assertEquals("19650101", field(out, "PID", 7));
        assertEquals("M", field(out, "PID", 8), "sex is kept");

        String address = field(out, "PID", 11);
        assertFalse(address.contains("Hauptstr"));
        assertFalse(address.contains("Berlin"));
        assertFalse(address.contains("10115"));
        assertTrue(address.endsWith("^BE^" + address.split("\\^")[4] + "^DE^H"), "state, country and type stay: " + address);
        assertEquals(5, address.split("\\^")[4].length(), "postal code keeps its length");

        String phone = field(out, "PID", 13);
        assertFalse(phone.contains("030123456"));
        assertFalse(phone.contains("hans.mueller"));
        assertTrue(phone.contains("^PRN^PH^"));
        assertTrue(phone.contains("@example.org"));

        assertEquals("", field(out, "PID", 23), "birth place is cleared");

        String telecom = field(out, "PID", 40);
        assertFalse(telecom.contains("1234567"), "PID-40 is anonymized in a v2.5 message: " + telecom);
        assertTrue(telecom.startsWith("^PRN^CP^^49^"));
    }

    @Test
    void identifiersKeepTypeCodesAndAreConsistent() {
        String out = run(MSG).getMessage();
        String[] ids = field(out, "PID", 3).split("~");
        assertTrue(ids[0].endsWith("^^^KH^PI"));
        assertTrue(ids[1].endsWith("^^^GKV^NIIP"));
        String patientId = ids[0].split("\\^")[0];
        assertNotEquals("123456", patientId);
        assertTrue(patientId.matches("\\d{6}"));
        String insuranceNumber = ids[1].split("\\^")[0];
        assertTrue(insuranceNumber.matches("[A-Z]\\d{9}"));

        String account = field(out, "PID", 18).split("\\^")[0];
        assertEquals(account, field(out, "PV1", 19).split("\\^")[0], "account and visit number map the same way");
        assertEquals(insuranceNumber, field(out, "IN1", 36), "the insurance number maps the same in PID-3 and IN1-36");

        assertNotEquals("654321", field(out, "MRG", 1).split("\\^")[0]);
    }

    @Test
    void anonymizesStaffNextOfKinAndInsured() {
        String out = run(MSG).getMessage();

        String operator = field(out, "EVN", 5);
        assertFalse(operator.contains("Schmidt"));
        assertFalse(operator.startsWith("4711"));
        assertTrue(operator.endsWith("^^^^^^KH"));

        String doctor = field(out, "PV1", 7);
        assertFalse(doctor.contains("Weber"));
        assertTrue(doctor.contains("^^^Dr."));

        assertFalse(field(out, "NK1", 2).contains("Müller"));
        assertFalse(field(out, "NK1", 4).contains("Hauptstr"));
        assertEquals("SPO^Spouse^HL70063", field(out, "NK1", 3), "relationship is kept");

        assertEquals(field(MSG, "IN1", 3), field(out, "IN1", 3), "insurance company id is kept");
        assertEquals(field(MSG, "IN1", 5), field(out, "IN1", 5), "insurance company address is kept");
        assertFalse(field(out, "IN1", 16).contains("Müller"));
        assertEquals("19650101", field(out, "IN1", 18));
    }

    @Test
    void sameNameMapsToSameReplacement() {
        String out = run(MSG).getMessage();
        String patientFamily = field(out, "PID", 5).split("\\^")[0];
        String kinFamily = field(out, "NK1", 2).split("\\^")[0];
        assertEquals(patientFamily, kinFamily);
    }

    @Test
    void freeTextAndConditionalRules() {
        String out = run(MSG).getMessage();
        assertEquals(HL7Anonymizer.TEXT_MARKER, field(out, "NTE", 3));
        assertEquals("98", field(out, "OBX", 1, 5), "numeric results stay");
        assertEquals(HL7Anonymizer.TEXT_MARKER, field(out, "OBX", 2, 5));
        assertEquals("^application^pdf^Base64^", field(out, "OBX", 3, 5), "embedded document data is removed");
    }

    @Test
    void warnsAboutUnknownZSegments() {
        HL7Anonymizer.Result r = run(MSG);
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.contains("ZXY")));
        assertEquals("Geheim", field(r.getMessage(), "ZXY", 2));
    }

    @Test
    void fieldRuleOverridesTypeRule() {
        AnonymizationProfile p = AnonymizationProfiles.defaultProfile();
        p.getFieldRules().add(new FieldRule("PID-5", Action.KEEP));
        p.getFieldRules().add(new FieldRule("ZXY-2", Action.CLEAR));
        String out = HL7Anonymizer.anonymize(MSG, p).getMessage();
        assertEquals(field(MSG, "PID", 5), field(out, "PID", 5));
        assertEquals("", field(out, "ZXY", 2));
    }

    @Test
    void componentRule() {
        AnonymizationProfile p = new AnonymizationProfile();
        p.setName("Only IDs");
        p.getFieldRules().add(new FieldRule("PID.3.1", Action.PSEUDONYM));
        AnonymizationProfiles.validate(p, false);
        assertEquals("PID-3.1", p.getFieldRules().get(0).getPath());
        String out = HL7Anonymizer.anonymize(MSG, p).getMessage();
        assertEquals(field(MSG, "PID", 5), field(out, "PID", 5));
        assertNotEquals(field(MSG, "PID", 3), field(out, "PID", 3));
        assertTrue(field(out, "PID", 3).contains("^^^KH^PI~"));
    }

    @Test
    void datesKeepPrecisionAndTimeZone() {
        AnonymizationProfile p = new AnonymizationProfile();
        p.setName("Dates");
        p.getFieldRules().add(new FieldRule("EVN-2", Action.DATE));
        String msg = "MSH|^~\\&|A|B|C|D|20261216||ADT^A01|1|P|2.5\rEVN|A01|20261216103045.1234+0100";
        String out = HL7Anonymizer.anonymize(msg, p).getMessage();
        assertEquals("20260101000000.0000+0100", field(out, "EVN", 2));
    }

    @Test
    void escapeSequencesSurvivePseudonyms() {
        AnonymizationProfile p = new AnonymizationProfile();
        p.setName("Escapes");
        p.getFieldRules().add(new FieldRule("PID-19", Action.PSEUDONYM));
        String msg = "MSH|^~\\&|A|B|C|D|20261216||ADT^A01|1|P|2.5\r" + seg("PID", 1, "1", 3, "1", 5, "X^Y", 19, "12\\F\\34");
        String out = HL7Anonymizer.anonymize(msg, p).getMessage();
        String ssn = field(out, "PID", 19);
        assertTrue(ssn.matches("\\d{2}\\\\F\\\\\\d{2}"), ssn);
    }

    @Test
    void customDelimiters() {
        String msg = "MSH#$*!%#A#B#C#D#20261216##ADT$A01#1#P#2.5\rPID#1##123$$$KH$PI##Meier$Anna";
        String out = run(msg).getMessage();
        String[] pid = out.split("\r")[1].split("#", -1);
        assertTrue(pid[3].endsWith("$$$KH$PI"));
        assertFalse(pid[5].contains("Meier"));
    }

    @Test
    void rejectsNonHL7() {
        assertThrows(IllegalArgumentException.class, () -> run("{\"resourceType\":\"Patient\"}"));
    }

    @Test
    void validationRejectsBadRules() {
        AnonymizationProfile p = new AnonymizationProfile();
        p.setName("Bad");
        p.getFieldRules().add(new FieldRule("PID 5", Action.NAME));
        assertThrows(IllegalArgumentException.class, () -> AnonymizationProfiles.validate(p, false));

        AnonymizationProfile q = new AnonymizationProfile();
        q.setName("Bad condition");
        FieldRule r = new FieldRule("OBX-5", Action.TEXT);
        r.setWhen("PID-2");
        q.getFieldRules().add(r);
        assertThrows(IllegalArgumentException.class, () -> AnonymizationProfiles.validate(q, false));
    }

    @Test
    void defaultProfileIsValidAndLabelled() {
        AnonymizationProfile p = AnonymizationProfiles.defaultProfile();
        AnonymizationProfiles.validate(AnonymizationProfiles.copy(p), true);
        AnonymizationProfiles.withLabels(p);
        FieldRule pid40 = p.getFieldRules().stream().filter(f -> f.getPath().equals("PID-40")).findFirst().orElseThrow();
        assertEquals("Patient Telecommunication Information", pid40.getLabel());
        String json = AnonymizationProfiles.toJson(p);
        assertTrue(json.contains("\"label\""));
        assertFalse(AnonymizationProfiles.fromJson(json).getFieldRules().stream().anyMatch(f -> f.getLabel() != null),
                "labels are not read back");
    }
}
