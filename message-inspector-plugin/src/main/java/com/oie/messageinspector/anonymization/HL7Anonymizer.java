/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.anonymization;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.oie.messageinspector.shared.AnonymizationProfile;
import com.oie.messageinspector.shared.AnonymizationProfile.Action;
import com.oie.messageinspector.shared.AnonymizationProfile.FieldRule;
import com.oie.messageinspector.shared.AnonymizationProfile.TypeRule;
import com.oie.messageinspector.shared.HL7SegmentDefs;

/**
 * Anonymizes an HL7v2 message in its raw ER7 form according to an {@link AnonymizationProfile}.
 *
 * <p>The message is not re-encoded: segment terminators, delimiters, escape sequences, repetitions
 * and empty components stay exactly as they were; only the selected values change. Replacements are
 * consistent within one call, so the same identifier or name gets the same replacement wherever it
 * occurs (e.g. PID-3 and MRG-1). Replacements are random, not derived from the original value, so
 * they cannot be reversed by hashing candidate values.
 */
public final class HL7Anonymizer {

    public static final String TEXT_MARKER = "ANONYMIZED";
    private static final String DEFAULT_VERSION = "2.5";

    private static final Pattern PATH = Pattern.compile("^([A-Z][A-Z0-9]{2})[-.](\\d{1,3})(?:\\.(\\d{1,3}))?(?:\\.(\\d{1,3}))?$");

    private static final String[] FAMILY_NAMES = {
        "Doe", "Roe", "Sample", "Example", "Tester", "Placeholder", "Specimen", "Demo", "Mock", "Anonymous" };
    private static final String[] GIVEN_NAMES = {
        "John", "Jane", "Alex", "Sam", "Chris", "Pat", "Taylor", "Jordan", "Casey", "Robin" };
    private static final String[] ORGANIZATIONS = {
        "Example Corp", "Sample Ltd", "Demo Inc", "Test Company", "Placeholder LLC" };
    private static final String[] STREETS = {
        "Example Street", "Sample Road", "Test Avenue", "Demo Lane", "Placeholder Way" };
    private static final String[] CITIES = {
        "Anytown", "Example City", "Sampleville", "Testville", "Demo City" };

    /** v2.1/v2.2 composite types and the current type with the same component layout. */
    private static final Map<String, String> LEGACY_TYPES = Map.ofEntries(
            Map.entry("PN", "XPN"),
            Map.entry("AD", "XAD"),
            Map.entry("TN", "XTN"),
            Map.entry("CN", "XCN"),
            Map.entry("CN_PHYSICIAN", "XCN"),
            Map.entry("CN_PERSON", "XCN"),
            Map.entry("CM_PRACTITIONER", "XCN"),
            Map.entry("CK", "CX"),
            Map.entry("CK_PAT_ID", "CX"),
            Map.entry("CK_ACCOUNT_NO", "CX"),
            Map.entry("CM_PAT_ID", "CX"),
            Map.entry("CM_PAT_ID_0192", "CX"),
            Map.entry("COMP_ID_DIGIT", "CX"),
            Map.entry("CM_LICENSE_NO", "DLN"),
            Map.entry("CM_PLN", "PLN"),
            Map.entry("CM_NDL", "NDL"));

    /** Types too generic to say what a field holds; the field's type in the newest version is used instead. */
    private static final Set<String> GENERIC_TYPES = Set.of("ST", "ID", "IS", "NM", "CM");

    /** Coded elements: identifier, text and coding system, followed by their alternates. */
    private static final Set<String> CODED_TYPES = Set.of("CE", "CWE", "CNE", "CF");

    private HL7Anonymizer() {}

    /** Outcome of one anonymization. */
    public static final class Result {
        private final String message;
        private final int replacedValues;
        private final List<String> changedFields;
        private final List<String> warnings;

        Result(String message, int replacedValues, List<String> changedFields, List<String> warnings) {
            this.message = message;
            this.replacedValues = replacedValues;
            this.changedFields = changedFields;
            this.warnings = warnings;
        }

        public String getMessage() { return message; }
        public int getReplacedValues() { return replacedValues; }
        public List<String> getChangedFields() { return changedFields; }
        public List<String> getWarnings() { return warnings; }
    }

    /** A parsed field rule path. Component and subcomponent are 0 when the rule targets the whole field. */
    static final class RulePath {
        final String segment;
        final int field;
        final int component;
        final int subcomponent;

        RulePath(String segment, int field, int component, int subcomponent) {
            this.segment = segment;
            this.field = field;
            this.component = component;
            this.subcomponent = subcomponent;
        }

        static RulePath parse(String path) {
            if (path == null) return null;
            Matcher m = PATH.matcher(path.trim().toUpperCase(Locale.ROOT));
            if (!m.matches()) return null;
            int field = Integer.parseInt(m.group(2));
            int comp = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
            int sub = m.group(4) != null ? Integer.parseInt(m.group(4)) : 0;
            if (field < 1 || (m.group(3) != null && comp < 1) || (m.group(4) != null && sub < 1)) return null;
            return new RulePath(m.group(1), field, comp, sub);
        }

        String normalized() {
            return segment + "-" + field + (component > 0 ? "." + component : "") + (subcomponent > 0 ? "." + subcomponent : "");
        }
    }

    public static Result anonymize(String message, AnonymizationProfile profile) {
        if (message == null || message.trim().isEmpty()) {
            throw new IllegalArgumentException("Message body is empty");
        }
        if (profile == null) {
            throw new IllegalArgumentException("No anonymization profile given");
        }
        return new Run(message, profile).execute();
    }

    // ------------------------------------------------------------------
    //  One anonymization run (holds the delimiters and replacement maps)
    // ------------------------------------------------------------------

    private static final class Run {
        private final String message;
        private final Map<String, List<CompiledRule>> fieldRules = new HashMap<>();
        private final Set<String> segmentsWithRules = new HashSet<>();
        private final Map<String, Action> typeRules = new HashMap<>();
        private final SecureRandom random = new SecureRandom();

        private char fieldSep = '|';
        private char compSep = '^';
        private char repSep = '~';
        private char escChar = '\\';
        private char subSep = '&';
        private String version = DEFAULT_VERSION;

        private final Map<String, String> pseudonyms = new HashMap<>();
        private final Set<String> usedPseudonyms = new HashSet<>();
        private final Map<String, Integer> familyIdx = new HashMap<>();
        private final Map<String, Integer> givenIdx = new HashMap<>();
        private final Map<String, Integer> orgIdx = new HashMap<>();
        private final Map<String, Integer> streetIdx = new HashMap<>();
        private final Map<String, Integer> cityIdx = new HashMap<>();
        private final Map<String, Integer> emailIdx = new HashMap<>();

        private int replaced;
        private final Set<String> changedFields = new LinkedHashSet<>();
        private final Set<String> warnings = new LinkedHashSet<>();

        Run(String message, AnonymizationProfile profile) {
            this.message = message;
            for (TypeRule tr : profile.getTypeRules()) {
                if (tr == null || tr.getDataType() == null || tr.getAction() == null) continue;
                typeRules.put(tr.getDataType().trim().toUpperCase(Locale.ROOT), tr.getAction());
            }
            for (FieldRule fr : profile.getFieldRules()) {
                if (fr == null || fr.getAction() == null) continue;
                RulePath p = RulePath.parse(fr.getPath());
                if (p == null) continue;
                RulePath when = fr.getWhen() != null && !fr.getWhen().trim().isEmpty() ? RulePath.parse(fr.getWhen()) : null;
                fieldRules.computeIfAbsent(p.segment + "-" + p.field, k -> new ArrayList<>())
                        .add(new CompiledRule(p, fr.getAction(), when, fr.getWhenValues()));
                segmentsWithRules.add(p.segment);
            }
        }

        Result execute() {
            List<String[]> segments = splitSegments(message);
            readDelimiters(segments);

            StringBuilder out = new StringBuilder(message.length());
            for (String[] seg : segments) {
                out.append(processSegment(seg[0])).append(seg[1]);
            }
            return new Result(out.toString(), replaced, new ArrayList<>(changedFields), new ArrayList<>(warnings));
        }

        /** Splits into [segment text, terminator] pairs so the original line endings survive. */
        private List<String[]> splitSegments(String msg) {
            List<String[]> result = new ArrayList<>();
            int start = 0;
            int i = 0;
            while (i < msg.length()) {
                char c = msg.charAt(i);
                if (c == '\r' || c == '\n') {
                    int end = i;
                    if (c == '\r' && i + 1 < msg.length() && msg.charAt(i + 1) == '\n') i++;
                    result.add(new String[] { msg.substring(start, end), msg.substring(end, i + 1) });
                    start = i + 1;
                }
                i++;
            }
            if (start < msg.length()) result.add(new String[] { msg.substring(start), "" });
            return result;
        }

        private void readDelimiters(List<String[]> segments) {
            for (String[] seg : segments) {
                String s = stripLeadingControl(seg[0]);
                if (isHeaderSegment(s) && s.length() > 3) {
                    fieldSep = s.charAt(3);
                    int end = s.indexOf(fieldSep, 4);
                    String enc = end < 0 ? s.substring(4) : s.substring(4, end);
                    if (enc.length() > 0) compSep = enc.charAt(0);
                    if (enc.length() > 1) repSep = enc.charAt(1);
                    if (enc.length() > 2) escChar = enc.charAt(2);
                    if (enc.length() > 3) subSep = enc.charAt(3);
                    if (s.startsWith("MSH")) {
                        String[] fields = s.split(Pattern.quote(String.valueOf(fieldSep)), -1);
                        if (fields.length > 11 && !fields[11].isEmpty()) {
                            String v = fields[11].split(Pattern.quote(String.valueOf(compSep)), -1)[0].trim();
                            if (!v.isEmpty()) version = v;
                        }
                        return;
                    }
                }
            }
            if (segments.isEmpty() || !isHeaderSegment(stripLeadingControl(segments.get(0)[0]))) {
                throw new IllegalArgumentException(
                        "Not an HL7v2 message. HL7v2 messages start with an MSH, FHS or BHS segment.");
            }
        }

        private String stripLeadingControl(String s) {
            int i = 0;
            while (i < s.length() && (s.charAt(i) == '\u000B' || s.charAt(i) == '﻿' || s.charAt(i) == ' ')) i++;
            return s.substring(i);
        }

        private boolean isHeaderSegment(String s) {
            return s.length() > 3 && (s.startsWith("MSH") || s.startsWith("FHS") || s.startsWith("BHS"));
        }

        private String processSegment(String segment) {
            int prefixLen = segment.length() - stripLeadingControl(segment).length();
            String prefix = segment.substring(0, prefixLen);
            String body = segment.substring(prefixLen);
            String[] parts = body.split(Pattern.quote(String.valueOf(fieldSep)), -1);
            if (parts.length < 2) return segment;
            String segName = parts[0].trim().toUpperCase(Locale.ROOT);
            if (segName.length() != 3) return segment;

            boolean header = isHeaderSegment(body);
            boolean touched = false;
            boolean zKnown = !segName.startsWith("Z") || HL7SegmentDefs.getSegmentDef(version, segName) != null
                    || segmentsWithRules.contains(segName);

            for (int i = 1; i < parts.length; i++) {
                if (header && i == 1) continue; // MSH-2 encoding characters
                int fieldNum = header ? i + 1 : i;
                String newValue = processField(segName, fieldNum, parts[i], parts, header);
                if (!newValue.equals(parts[i])) {
                    parts[i] = newValue;
                    changedFields.add(segName + "-" + fieldNum);
                    touched = true;
                }
            }
            if (!zKnown && !touched) {
                warnings.add("Segment " + segName + " has no known definition and no field rules; its content was not anonymized.");
            }
            return touched ? prefix + String.join(String.valueOf(fieldSep), parts) : segment;
        }

        private String processField(String segName, int fieldNum, String value, String[] parts, boolean header) {
            if (value.isEmpty() || isNullValue(value)) return value;

            List<CompiledRule> rules = fieldRules.get(segName + "-" + fieldNum);
            boolean ruleMatched = false;
            String current = value;
            String fieldType = effectiveType(segName, fieldNum);

            if (rules != null) {
                // A matching whole-field rule wins; otherwise component rules apply one after another.
                CompiledRule whole = null;
                List<CompiledRule> partial = new ArrayList<>();
                for (CompiledRule r : rules) {
                    if (!r.applies(parts, header, this)) continue;
                    ruleMatched = true;
                    if (r.path.component == 0) {
                        if (whole == null) whole = r;
                    } else {
                        partial.add(r);
                    }
                }
                if (whole != null) {
                    return applyToField(current, whole.action, fieldType);
                }
                for (CompiledRule r : partial) {
                    current = applyToPart(current, r.path.component, r.path.subcomponent, r.action);
                }
                if (ruleMatched) return current;
            }

            if (fieldType != null) {
                Action typeAction = typeRules.get(fieldType);
                if (typeAction != null) return applyToField(current, typeAction, fieldType);
            }
            return current;
        }

        /**
         * The data type that rules and replacements use for a field. v2.1 and v2.2 named the
         * composite types differently (AD, PN, CN_PHYSICIAN, CM_PAT_ID ...) or used generic types
         * (ST, ID, NM, CM) for fields that later versions type as XPN, CX and so on; both are mapped
         * to the current type, so type rules such as "XAD" also cover a v2.2 PID-11. Fields withdrawn
         * in the message version (type "-") get the type of the newest version that still defines it.
         */
        private String effectiveType(String segName, int fieldNum) {
            HL7SegmentDefs.FieldDef def = HL7SegmentDefs.findTypedFieldDef(version, segName, fieldNum);
            String type = def != null && def.dataType != null ? def.dataType.trim().toUpperCase(Locale.ROOT) : null;
            if (type == null) return null;
            String alias = LEGACY_TYPES.get(type);
            if (alias != null) return alias;
            if (GENERIC_TYPES.contains(type) && isLegacyVersion()) {
                HL7SegmentDefs.FieldDef current = HL7SegmentDefs.findTypedFieldDef(null, segName, fieldNum);
                if (current != null && current.dataType != null) {
                    String t = current.dataType.trim().toUpperCase(Locale.ROOT);
                    return LEGACY_TYPES.getOrDefault(t, t);
                }
            }
            return type;
        }

        /** v2.1 and v2.2 (and anything older), where the generic types stood for later composites. */
        private boolean isLegacyVersion() {
            String[] parts = version.split("\\.");
            try {
                int major = Integer.parseInt(parts[0].trim());
                int minor = parts.length > 1 ? Integer.parseInt(parts[1].replaceAll("\\D.*", "")) : 0;
                return major < 2 || (major == 2 && minor < 3);
            } catch (NumberFormatException e) {
                return false;
            }
        }

        // ------------------------------------------------------------------
        //  Applying actions
        // ------------------------------------------------------------------

        private String applyToField(String value, Action action, String type) {
            switch (action) {
                case KEEP:
                    return value;
                case CLEAR:
                    replaced++;
                    return "";
                case TEXT:
                    replaced++;
                    return TEXT_MARKER;
                default:
                    break;
            }
            String[] reps = split(value, repSep);
            for (int r = 0; r < reps.length; r++) {
                if (reps[r].isEmpty() || isNullValue(reps[r])) continue;
                reps[r] = applyToRepetition(reps[r], action, type);
            }
            return String.join(String.valueOf(repSep), reps);
        }

        private String applyToRepetition(String rep, Action action, String type) {
            Action effective = action == Action.AUTO ? autoAction(type) : action;
            String t = type != null ? type : "";
            switch (effective) {
                case PSEUDONYM:
                    if (t.equals("XON")) {
                        return mapComponents(rep, 3, this::pseudonym, 10, this::pseudonym);
                    }
                    if (isCodedType(t)) {
                        // 1, 4 and 10 are identifiers; 2, 5, 9 and 11 are their texts, e.g. the person's name
                        rep = mapComponents(rep, 1, this::pseudonym, 4, this::pseudonym, 10, this::pseudonym);
                        rep = mapComponents(rep, 2, v -> "", 5, v -> "");
                        return mapComponents(rep, 9, v -> "", 11, v -> "");
                    }
                    return mapComponents(rep, 1, this::pseudonym);
                case NAME:
                    return applyName(rep, t);
                case ADDRESS:
                    return applyAddress(rep, t);
                case PHONE:
                    return applyPhone(rep, t);
                case DATE:
                    return mapSubcomponent(rep, 1, 1, this::coarsenDate);
                case CLEAR:
                    replaced++;
                    return "";
                case TEXT:
                    replaced++;
                    return TEXT_MARKER;
                case KEEP:
                default:
                    return rep;
            }
        }

        /** CE, CWE, CNE and CF, including the table-specific names of older versions (CE_0184). */
        private boolean isCodedType(String type) {
            int suffix = type.indexOf('_');
            return CODED_TYPES.contains(suffix < 0 ? type : type.substring(0, suffix));
        }

        /** A rule that targets a component or subcomponent: the data type of the part is unknown. */
        private String applyToPart(String value, int comp, int sub, Action action) {
            if (action == Action.KEEP) return value;
            String[] reps = split(value, repSep);
            for (int r = 0; r < reps.length; r++) {
                if (reps[r].isEmpty()) continue;
                UnaryOperator<String> op = partOperation(action);
                reps[r] = sub > 0 ? mapSubcomponent(reps[r], comp, sub, op) : mapComponents(reps[r], comp, op);
            }
            return String.join(String.valueOf(repSep), reps);
        }

        private UnaryOperator<String> partOperation(Action action) {
            switch (action) {
                case CLEAR: return v -> "";
                case TEXT: return v -> TEXT_MARKER;
                case DATE: return this::coarsenDate;
                case NAME: return this::fakeFamily;
                case ADDRESS: return this::fakeCity;
                case PHONE:
                case PSEUDONYM:
                case AUTO:
                default:
                    return this::pseudonym;
            }
        }

        private Action autoAction(String type) {
            if (type == null) return Action.PSEUDONYM;
            switch (type) {
                case "XPN": case "XCN": case "PPN": case "NDL": case "CNN": case "XON": case "PN": case "CN":
                    return Action.NAME;
                case "XAD": case "AD":
                    return Action.ADDRESS;
                case "XTN": case "TN":
                    return Action.PHONE;
                case "TS": case "DT": case "DTM": case "DIN":
                    return Action.DATE;
                case "FT": case "TX":
                    return Action.TEXT;
                case "CE": case "CWE": case "CNE": case "CF":
                    return Action.CLEAR;
                default:
                    return Action.PSEUDONYM;
            }
        }

        private String applyName(String rep, String type) {
            switch (type) {
                case "XCN": case "PPN": case "CN":
                    // 1 ID, 2 family name (FN), 3 given, 4 middle; keep suffix, prefix, degree, codes
                    rep = mapComponents(rep, 1, this::pseudonym);
                    rep = mapFamilyComponent(rep, 2);
                    return mapComponents(rep, 3, this::fakeGiven, 4, this::fakeGiven);
                case "NDL": {
                    // 1 is a CNN in subcomponents: 1 ID, 2 family, 3 given, 4 middle
                    rep = mapSubcomponent(rep, 1, 1, this::pseudonym);
                    rep = mapSubcomponent(rep, 1, 2, this::fakeFamily);
                    rep = mapSubcomponent(rep, 1, 3, this::fakeGiven);
                    return mapSubcomponent(rep, 1, 4, this::fakeGiven);
                }
                case "CNN":
                    rep = mapComponents(rep, 1, this::pseudonym, 2, this::fakeFamily);
                    return mapComponents(rep, 3, this::fakeGiven, 4, this::fakeGiven);
                case "XON":
                    return mapComponents(rep, 1, this::fakeOrganization, 3, this::pseudonym, 10, this::pseudonym);
                case "XPN": case "PN":
                    rep = mapFamilyComponent(rep, 1);
                    return mapComponents(rep, 2, this::fakeGiven, 3, this::fakeGiven);
                default:
                    if (rep.indexOf(compSep) >= 0) return mapComponents(rep, 1, this::fakeFamily);
                    return fakeFamily(rep);
            }
        }

        /** FN: 1 surname, 2 own surname prefix, 3 own surname, 4 partner prefix, 5 partner surname. */
        private String mapFamilyComponent(String rep, int comp) {
            String[] comps = split(rep, compSep);
            if (comps.length < comp || comps[comp - 1].isEmpty()) return rep;
            String[] subs = split(comps[comp - 1], subSep);
            for (int s = 0; s < subs.length; s++) {
                if (subs[s].isEmpty() || isNullValue(subs[s])) continue;
                String before = subs[s];
                subs[s] = (s == 1 || s == 3) ? "" : fakeFamily(subs[s]);
                if (!subs[s].equals(before)) replaced++;
            }
            comps[comp - 1] = String.join(String.valueOf(subSep), subs);
            return String.join(String.valueOf(compSep), comps);
        }

        private String applyAddress(String rep, String type) {
            if (!type.equals("XAD") && !type.equals("AD")) {
                if (rep.indexOf(compSep) >= 0) return mapComponents(rep, 1, this::fakeCity);
                return fakeCity(rep);
            }
            // 1 street (SAD: 1 street address, 2 street name, 3 dwelling number)
            String[] comps = split(rep, compSep);
            if (comps.length >= 1 && !comps[0].isEmpty()) {
                String[] subs = split(comps[0], subSep);
                String street = subs[0];
                if (!street.isEmpty() && !isNullValue(street)) {
                    subs[0] = fakeStreet(street, true);
                    countIfChanged(street, subs[0]);
                }
                if (subs.length > 1 && !subs[1].isEmpty() && !isNullValue(subs[1])) {
                    String before = subs[1];
                    subs[1] = fakeStreet(street.isEmpty() ? subs[1] : street, false);
                    countIfChanged(before, subs[1]);
                }
                if (subs.length > 2 && !subs[2].isEmpty() && !isNullValue(subs[2])) {
                    String before = subs[2];
                    subs[2] = pseudonym(subs[2]);
                    countIfChanged(before, subs[2]);
                }
                comps[0] = String.join(String.valueOf(subSep), subs);
            }
            String joined = String.join(String.valueOf(compSep), comps);
            // 2 other designation, 3 city, 5 postal code, 8 other geographic designation,
            // 9 county/parish, 10 census tract, 19 addressee; keep state, country, type, dates
            joined = mapComponents(joined, 2, v -> "", 3, this::fakeCity);
            joined = mapComponents(joined, 5, this::pseudonym, 8, v -> "");
            joined = mapComponents(joined, 9, v -> "", 10, v -> "");
            return mapComponents(joined, 19, v -> "");
        }

        private String applyPhone(String rep, String type) {
            if (!type.equals("XTN")) {
                return mapComponents(rep, 1, this::pseudonym);
            }
            // 1 formatted number, 4 e-mail, 6 area code, 7 local number, 8 extension, 9 any text,
            // 12 unformatted number; keep use code, equipment type and country code
            rep = mapComponents(rep, 1, this::pseudonym, 4, this::fakeEmail);
            rep = mapComponents(rep, 6, this::pseudonym, 7, this::pseudonym);
            rep = mapComponents(rep, 8, this::pseudonym, 9, v -> "");
            return mapComponents(rep, 12, this::pseudonym);
        }

        // ------------------------------------------------------------------
        //  Structural helpers
        // ------------------------------------------------------------------

        private String[] split(String value, char sep) {
            return value.split(Pattern.quote(String.valueOf(sep)), -1);
        }

        private String mapComponents(String rep, int comp, UnaryOperator<String> op) {
            return mapComponents(rep, comp, op, 0, null);
        }

        private String mapComponents(String rep, int c1, UnaryOperator<String> op1, int c2, UnaryOperator<String> op2) {
            return mapComponents(rep, c1, op1, c2, op2, 0, null);
        }

        private String mapComponents(String rep, int c1, UnaryOperator<String> op1, int c2, UnaryOperator<String> op2,
                                     int c3, UnaryOperator<String> op3) {
            String[] comps = split(rep, compSep);
            boolean changed = false;
            int[] idx = { c1, c2, c3 };
            List<UnaryOperator<String>> ops = new ArrayList<>();
            ops.add(op1);
            ops.add(op2);
            ops.add(op3);
            for (int k = 0; k < idx.length; k++) {
                int c = idx[k];
                if (c < 1 || c > comps.length || ops.get(k) == null) continue;
                String before = comps[c - 1];
                if (before.isEmpty() || isNullValue(before)) continue;
                String after = ops.get(k).apply(before);
                if (!after.equals(before)) {
                    comps[c - 1] = after;
                    replaced++;
                    changed = true;
                }
            }
            return changed ? String.join(String.valueOf(compSep), comps) : rep;
        }

        private String mapSubcomponent(String rep, int comp, int sub, UnaryOperator<String> op) {
            String[] comps = split(rep, compSep);
            if (comp > comps.length) return rep;
            String[] subs = split(comps[comp - 1], subSep);
            if (sub > subs.length) return rep;
            String before = subs[sub - 1];
            if (before.isEmpty() || isNullValue(before)) return rep;
            String after = op.apply(before);
            if (after.equals(before)) return rep;
            replaced++;
            subs[sub - 1] = after;
            comps[comp - 1] = String.join(String.valueOf(subSep), subs);
            return String.join(String.valueOf(compSep), comps);
        }

        private void countIfChanged(String before, String after) {
            if (!before.equals(after)) replaced++;
        }

        private boolean isNullValue(String v) {
            return "\"\"".equals(v);
        }

        // ------------------------------------------------------------------
        //  Replacement values
        // ------------------------------------------------------------------

        /** Format-preserving random replacement; escape sequences and punctuation stay. */
        private String pseudonym(String value) {
            String existing = pseudonyms.get(value);
            if (existing != null) return existing;
            String candidate = value;
            for (int attempt = 0; attempt < 20; attempt++) {
                candidate = randomize(value);
                if (!candidate.equals(value) && !usedPseudonyms.contains(candidate)) break;
            }
            pseudonyms.put(value, candidate);
            usedPseudonyms.add(candidate);
            return candidate;
        }

        private String randomize(String value) {
            StringBuilder sb = new StringBuilder(value.length());
            boolean inEscape = false;
            boolean prevDigit = false;
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == escChar) {
                    inEscape = !inEscape;
                    sb.append(c);
                    prevDigit = false;
                    continue;
                }
                if (inEscape) {
                    sb.append(c);
                    continue;
                }
                if (c >= '0' && c <= '9') {
                    // A number keeps its leading zero (or lack of one), so its numeric width stays.
                    boolean leading = !prevDigit;
                    if (leading && c != '0') sb.append((char) ('1' + random.nextInt(9)));
                    else if (leading) sb.append('0');
                    else sb.append((char) ('0' + random.nextInt(10)));
                    prevDigit = true;
                } else if (Character.isLetter(c)) {
                    char base = Character.isLowerCase(c) ? 'a' : 'A';
                    sb.append((char) (base + random.nextInt(26)));
                    prevDigit = false;
                } else {
                    sb.append(c);
                    prevDigit = false;
                }
            }
            return sb.toString();
        }

        private String fakeFamily(String value) {
            return pick(FAMILY_NAMES, familyIdx, value);
        }

        private String fakeGiven(String value) {
            // A given name component may hold several names ("Mary Ann"): map the whole value.
            return pick(GIVEN_NAMES, givenIdx, value);
        }

        private String fakeOrganization(String value) {
            return pick(ORGANIZATIONS, orgIdx, value);
        }

        private String fakeCity(String value) {
            return pick(CITIES, cityIdx, value);
        }

        private String fakeStreet(String street, boolean withNumber) {
            String key = street.toUpperCase(Locale.ROOT);
            Integer n = streetIdx.get(key);
            if (n == null) {
                n = streetIdx.size();
                streetIdx.put(key, n);
            }
            String name = STREETS[n % STREETS.length];
            if (n >= STREETS.length) name = name + " " + (n / STREETS.length + 1);
            return withNumber ? (n + 1) + " " + name : name;
        }

        private String fakeEmail(String value) {
            String key = value.toLowerCase(Locale.ROOT);
            Integer n = emailIdx.get(key);
            if (n == null) {
                n = emailIdx.size() + 1;
                emailIdx.put(key, n);
            }
            return "anonymized" + n + "@example.org";
        }

        private String pick(String[] list, Map<String, Integer> index, String value) {
            String key = value.trim().toUpperCase(Locale.ROOT);
            Integer n = index.get(key);
            if (n == null) {
                n = index.size();
                index.put(key, n);
            }
            String fake = list[n % list.length];
            if (n >= list.length) fake = fake + " " + (n / list.length + 1);
            boolean upper = value.equals(value.toUpperCase(Locale.ROOT)) && !value.equals(value.toLowerCase(Locale.ROOT));
            return upper ? fake.toUpperCase(Locale.ROOT) : fake;
        }

        /** Keeps the year and the precision: YYYYMMDDHHMMSS.ffff+ZZZZ becomes YYYY0101000000.0000+ZZZZ. */
        private String coarsenDate(String value) {
            StringBuilder sb = new StringBuilder(value.length());
            int digit = 0;
            boolean inZone = false;
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (!inZone && (c == '+' || c == '-') && i > 0) inZone = true;
                if (inZone || c < '0' || c > '9') {
                    sb.append(c);
                    continue;
                }
                if (digit < 4) sb.append(c);
                else if (digit == 4 || digit == 6) sb.append('0');
                else if (digit == 5 || digit == 7) sb.append('1');
                else sb.append('0');
                digit++;
            }
            return sb.toString();
        }

        /** First component of a field of the current segment, for rule conditions. */
        String conditionValue(String[] parts, boolean header, RulePath when) {
            int idx = header ? when.field - 1 : when.field;
            if (idx < 1 || idx >= parts.length) return "";
            String v = parts[idx];
            int rep = v.indexOf(repSep);
            if (rep >= 0) v = v.substring(0, rep);
            int comp = v.indexOf(compSep);
            if (comp >= 0) v = v.substring(0, comp);
            return v.trim();
        }
    }

    private static final class CompiledRule {
        final RulePath path;
        final Action action;
        final RulePath when;
        final Set<String> whenValues;

        CompiledRule(RulePath path, Action action, RulePath when, List<String> values) {
            this.path = path;
            this.action = action;
            this.when = when;
            Set<String> set = new HashSet<>();
            if (values != null) {
                for (String v : values) {
                    if (v != null && !v.trim().isEmpty()) set.add(v.trim().toUpperCase(Locale.ROOT));
                }
            }
            this.whenValues = set;
        }

        boolean applies(String[] parts, boolean header, Run run) {
            if (when == null) return true;
            if (!when.segment.equals(path.segment)) return false;
            String v = run.conditionValue(parts, header, when).toUpperCase(Locale.ROOT);
            return whenValues.isEmpty() ? !v.isEmpty() : whenValues.contains(v);
        }
    }
}
