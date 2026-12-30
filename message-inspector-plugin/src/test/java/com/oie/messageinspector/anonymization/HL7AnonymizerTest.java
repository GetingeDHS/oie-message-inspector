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
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.oie.messageinspector.shared.AnonymizationProfile;
import com.oie.messageinspector.shared.AnonymizationProfile.Action;
import com.oie.messageinspector.shared.AnonymizationProfile.FieldRule;

class HL7AnonymizerTest {

    private static final String MSG = String.join("\r",
            "MSH|^~\\&|HIS|HOSP|OIE|HOSP|20261216103000||ADT^A08^ADT_A01|MSG0001|P|2.5|||AL|NE||UNICODE UTF-8",
            seg("EVN", 1, "A08", 2, "20261216103000", 5, "4711^Johnson^Emily^^^^^^HOSP"),
            seg("PID", 1, "1", 3, "123456^^^HOSP^PI~A123456789^^^INS^NIIP", 5, "Smith^Renée^Ann^^Dr.^^L",
                    7, "19650312", 8, "F", 11, "12 Oak Street^^Boston^MA^02115^USA^H",
                    13, "6175551234^PRN^PH^^^617^5551234~^NET^Internet^renee.smith@mail.example",
                    18, "778899^^^HOSP^AN", 23, "Chicago", 40, "^PRN^CP^^1^617^5559876"),
            seg("NK1", 1, "1", 2, "Smith^Robert^^^^^L", 3, "SPO^Spouse^HL70063",
                    4, "12 Oak Street^^Boston^^02115^USA", 5, "6175551234"),
            seg("PV1", 1, "1", 2, "I", 3, "WARD1^101^1^HOSP", 7, "1234^Brown^Michael^^^Dr.", 19, "778899^^^HOSP^VN"),
            seg("MRG", 1, "654321^^^HOSP^PI", 3, "778800^^^HOSP^AN"),
            seg("IN1", 1, "1", 2, "HP01^Acme Health Plan", 3, "108310400^^^^NIIP", 4, "Acme Health Plan",
                    5, "100 Insurance Plaza^^Hartford^CT^06103^USA", 16, "Smith^Renée^^^^^L", 17, "01",
                    18, "19650312", 19, "12 Oak Street^^Boston^^02115^USA", 36, "A123456789"),
            seg("NTE", 1, "1", 2, "P", 3, "Patient asks for a call back from Mrs. Smith at 617 555 1234"),
            seg("OBX", 1, "1", 2, "NM", 3, "GLU^Glucose", 5, "98", 6, "mg/dl", 7, "70-110", 8, "N", 11, "F"),
            seg("OBX", 1, "2", 2, "TX", 3, "REPORT^Report", 5, "Patient Renée Smith, born 1965-03-12", 11, "F"),
            seg("OBX", 1, "3", 2, "ED", 3, "PDF^Discharge letter", 5, "^application^pdf^Base64^JVBERi0xLjQK", 11, "F"),
            seg("ZXY", 1, "1", 2, "Secret"));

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
        assertFalse(name.contains("Smith"));
        assertFalse(name.contains("Renée"));
        assertTrue(name.endsWith("^^Dr.^^L"), "suffix, prefix and name type stay: " + name);

        assertEquals("19650101", field(out, "PID", 7));
        assertEquals("F", field(out, "PID", 8), "sex is kept");

        String address = field(out, "PID", 11);
        assertFalse(address.contains("Oak Street"));
        assertFalse(address.contains("Boston"));
        assertFalse(address.contains("02115"));
        assertTrue(address.endsWith("^MA^" + address.split("\\^")[4] + "^USA^H"), "state, country and type stay: " + address);
        assertEquals(5, address.split("\\^")[4].length(), "postal code keeps its length");

        String phone = field(out, "PID", 13);
        assertFalse(phone.contains("6175551234"));
        assertFalse(phone.contains("renee.smith"));
        assertTrue(phone.contains("^PRN^PH^"));
        assertTrue(phone.contains("@example.org"));

        assertEquals("", field(out, "PID", 23), "birth place is cleared");

        String telecom = field(out, "PID", 40);
        assertFalse(telecom.contains("5559876"), "PID-40 is anonymized in a v2.5 message: " + telecom);
        assertTrue(telecom.startsWith("^PRN^CP^^1^"));
    }

    @Test
    void identifiersKeepTypeCodesAndAreConsistent() {
        String out = run(MSG).getMessage();
        String[] ids = field(out, "PID", 3).split("~");
        assertTrue(ids[0].endsWith("^^^HOSP^PI"));
        assertTrue(ids[1].endsWith("^^^INS^NIIP"));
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
        assertFalse(operator.contains("Johnson"));
        assertFalse(operator.startsWith("4711"));
        assertTrue(operator.endsWith("^^^^^^HOSP"));

        String doctor = field(out, "PV1", 7);
        assertFalse(doctor.contains("Brown"));
        assertTrue(doctor.contains("^^^Dr."));

        assertFalse(field(out, "NK1", 2).contains("Smith"));
        assertFalse(field(out, "NK1", 4).contains("Oak Street"));
        assertEquals("SPO^Spouse^HL70063", field(out, "NK1", 3), "relationship is kept");

        assertEquals(field(MSG, "IN1", 3), field(out, "IN1", 3), "insurance company id is kept");
        assertEquals(field(MSG, "IN1", 5), field(out, "IN1", 5), "insurance company address is kept");
        assertFalse(field(out, "IN1", 16).contains("Smith"));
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
        assertEquals("Secret", field(r.getMessage(), "ZXY", 2));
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
        assertTrue(field(out, "PID", 3).contains("^^^HOSP^PI~"));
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
        String msg = "MSH#$*!%#A#B#C#D#20261216##ADT$A01#1#P#2.5\rPID#1##123$$$HOSP$PI##Miller$Grace";
        String out = run(msg).getMessage();
        String[] pid = out.split("\r")[1].split("#", -1);
        assertTrue(pid[3].endsWith("$$$HOSP$PI"));
        assertFalse(pid[5].contains("Miller"));
    }

    @Test
    void legacyVersion22TypesAreCovered() {
        String msg = String.join("\r",
                "MSH|^~\\&|HIS|HOSP|OIE|HOSP|20261216||ADT^A01|1|P|2.2",
                seg("EVN", 1, "A01", 2, "20261216", 5, "JSMITH"),
                seg("PID", 1, "1", 2, "778899", 3, "123456^^^HOSP^PI", 5, "Smith^Jane", 6, "Miller",
                        7, "19650312", 8, "F", 11, "12 Oak Street^^Boston^MA^02115^USA^H", 13, "6175551234"),
                seg("NK1", 1, "1", 2, "Smith^Robert", 4, "12 Oak Street^^Boston^^02115^USA", 5, "6175551234"),
                seg("PV1", 1, "1", 2, "I", 7, "1234^Brown^Michael^^^Dr.", 19, "445566"),
                seg("IN1", 1, "1", 3, "108310400", 5, "100 Insurance Plaza^^Hartford^CT^06103^USA", 16, "Smith^Jane"));
        String out = run(msg).getMessage();

        String address = field(out, "PID", 11);
        assertFalse(address.contains("Oak Street"), address);
        assertFalse(address.contains("Boston"), address);
        assertTrue(address.endsWith("^MA^" + address.split("\\^")[4] + "^USA^H"), address);
        assertFalse(field(out, "PID", 5).contains("Smith"));
        assertFalse(field(out, "PID", 6).contains("Miller"), "PID-6 is ST in v2.2 and XPN later");
        assertNotEquals("778899", field(out, "PID", 2));
        assertTrue(field(out, "PID", 3).endsWith("^^^HOSP^PI"));
        assertNotEquals("123456", field(out, "PID", 3).split("\\^")[0]);
        assertEquals("19650101", field(out, "PID", 7));
        assertNotEquals("6175551234", field(out, "PID", 13));
        assertFalse(field(out, "NK1", 2).contains("Smith"));
        assertFalse(field(out, "NK1", 4).contains("Oak Street"));
        assertFalse(field(out, "PV1", 7).contains("Brown"));
        assertNotEquals("445566", field(out, "PV1", 19));
        assertNotEquals("JSMITH", field(out, "EVN", 5), "EVN-5 is ID in v2.2 and XCN later");
        assertFalse(field(out, "IN1", 16).contains("Smith"));
        assertEquals("108310400", field(out, "IN1", 3), "insurance company id is kept");
        assertEquals(field(msg, "IN1", 5), field(out, "IN1", 5), "insurance company address is kept");
    }

    @Test
    void legacyVersion21TypesAreCovered() {
        String msg = String.join("\r",
                "MSH|^~\\&|HIS|HOSP|OIE|HOSP|20261216||ADT^A01|1|P|2.1",
                seg("PID", 1, "1", 3, "123456", 4, "A-99", 5, "Smith^Jane", 11, "12 Oak Street^^Boston^MA^02115"),
                seg("PV1", 1, "1", 2, "I", 7, "1234^Brown^Michael", 19, "445566"));
        String out = run(msg).getMessage();
        assertNotEquals("123456", field(out, "PID", 3));
        assertNotEquals("A-99", field(out, "PID", 4), "PID-4 is ST in v2.1 and CX later");
        assertFalse(field(out, "PID", 5).contains("Smith"));
        assertFalse(field(out, "PID", 11).contains("Oak Street"));
        assertFalse(field(out, "PV1", 7).contains("Brown"));
        assertNotEquals("445566", field(out, "PV1", 19), "PV1-19 is NM in v2.1 and CX later");
    }

    @Test
    void withdrawnFieldsKeepTheirLastType() {
        // PID-2, PID-4 and PID-9 are withdrawn in v2.7 (type "-") but still sent.
        String msg = "MSH|^~\\&|A|B|C|D|20261216||ADT^A01|1|P|2.7\r"
                + seg("PID", 1, "1", 2, "778899", 3, "123456^^^HOSP^PI", 4, "A99^^^HOSP", 5, "Smith^Jane", 9, "Miller^Ann");
        String out = run(msg).getMessage();
        assertNotEquals("778899", field(out, "PID", 2));
        assertNotEquals("A99", field(out, "PID", 4).split("\\^")[0]);
        assertFalse(field(out, "PID", 9).contains("Miller"));
    }

    @Test
    void genericTypesStayGenericInCurrentVersions() {
        AnonymizationProfile p = new AnonymizationProfile();
        p.setName("CX only");
        p.getTypeRules().add(new AnonymizationProfile.TypeRule("CX", Action.PSEUDONYM));
        // PID-19 is ST in v2.5; only v2.1/v2.2 fields are mapped to their later types.
        String msg = "MSH|^~\\&|A|B|C|D|20261216||ADT^A01|1|P|2.5\r" + seg("PID", 1, "1", 19, "123-45-6789");
        assertEquals("123-45-6789", field(HL7Anonymizer.anonymize(msg, p).getMessage(), "PID", 19));
    }

    private static final String STAFF_KEY = "S4711^Harper Olivia^L^X6644^Harper O.^HR^^^Olivia Harper";

    /** A staff master file message (MFN^M02) with every personal field of STF and PRA filled. */
    private static String staffMessage(String version) {
        return String.join("\r",
                "MSH|^~\\&|HR|HOSP|OIE|HOSP|20261216103000||MFN^M02^MFN_M02|MSG0002|P|" + version,
                seg("MFI", 1, "STF^Staff Master^HL70175", 3, "UPD", 6, "AL"),
                seg("MFE", 1, "MUP", 2, "CTRL1", 4, STAFF_KEY, 5, "CWE"),
                seg("STF", 1, STAFF_KEY, 2, "S4711~U8822", 3, "Harper^Olivia^Quinn^^Dr.",
                        4, "P^Physician^HL70182", 5, "F", 6, "19710423", 7, "A", 8, "CARD^Cardiology^L",
                        10, "6175554321", 11, "77 Maple Avenue^^Springfield^MA^01103^USA^H",
                        12, "20100701", 14, "S9955^Bennett Lucas^L^X3377^Bennett L.^HR",
                        15, "olivia.harper@mail.example~oharper@home.example", 17, "M",
                        18, "Chief of Cardiology", 19, "4^2^Heads the heart center", 22, "D7654321^MA^20301231",
                        27, "RACE1", 28, "ETHNIC1", 31, "20260214", 32, "Y", 40, "RELIGION1",
                        41, "^image^png^Base64^iVBORw0KGgo"),
                seg("PRA", 1, STAFF_KEY, 2, "G1^Heart Group^L", 3, "AT", 5, "CARD^Board^C^20050101",
                        6, "LIC90817^SL^MA^20301231~DEA66554^DEA", 7, "ADMIT^A^20301231"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.1", "2.2", "2.3", "2.3.1", "2.4", "2.5", "2.5.1", "2.6", "2.7", "2.7.1", "2.8", "2.8.1", "2.8.2", "2.9"})
    void staffMasterFileHoldsNoPersonalData(String version) {
        String out = run(staffMessage(version)).getMessage();
        List<String> leaked = Stream.of("S4711", "U8822", "Harper", "Olivia", "Quinn", "19710423", "6175554321", "Maple",
                "Springfield", "01103", "S9955", "Bennett", "X3377", "X6644", "harper", "mail.example", "home.example",
                "Chief of Cardiology", "heart center", "D7654321", "RACE1", "ETHNIC1", "20260214", "RELIGION1",
                "iVBORw0KGgo", "LIC90817", "DEA66554").filter(out::contains).collect(Collectors.toList());
        assertEquals(List.of(), leaked);
    }

    @Test
    void staffMasterFileKeepsKeysConsistentAndCodesReadable() {
        String msg = staffMessage("2.5");
        String out = run(msg).getMessage();

        String key = field(out, "STF", 1);
        assertTrue(key.matches("[A-Z]\\d{4}\\^\\^L\\^[A-Z]\\d{4}\\^\\^HR\\^\\^\\^"), "identifiers and coding systems stay, texts go: " + key);
        assertEquals(key, field(out, "MFE", 4), "MFE-4 repeats the staff key");
        assertEquals(key, field(out, "PRA", 1), "PRA-1 repeats the staff key");
        assertEquals(key.split("\\^")[0], field(out, "STF", 2).split("~")[0]);

        assertEquals("19710101", field(out, "STF", 6));
        assertTrue(field(out, "STF", 14).matches("[A-Z]\\d{4}\\^\\^L\\^[A-Z]\\d{4}\\^\\^HR"), field(out, "STF", 14));
        assertEquals("", field(out, "STF", 15));
        assertEquals("4^2^", field(out, "STF", 19));
        assertEquals("20260101", field(out, "STF", 31));
        assertTrue(field(out, "PRA", 6).matches("[A-Z]{3}\\d{5}\\^SL\\^MA\\^20301231~[A-Z]{3}\\d{5}\\^DEA"), field(out, "PRA", 6));

        for (int f : new int[] { 4, 5, 7, 8, 12, 17, 32 }) {
            assertEquals(field(msg, "STF", f), field(out, "STF", f), "STF-" + f + " is kept");
        }
        for (int f : new int[] { 2, 3, 5, 7 }) {
            assertEquals(field(msg, "PRA", f), field(out, "PRA", f), "PRA-" + f + " is kept");
        }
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
