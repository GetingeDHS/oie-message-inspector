/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.mirth.connect.server.controllers.ConfigurationController;
import com.oie.messageinspector.anonymization.AnonymizationProfiles;
import com.oie.messageinspector.shared.AnonymizationProfile;

/**
 * Keeps the user-defined anonymization profiles in the OIE configuration table, so every user
 * of the server sees the same profiles. The built-in default profile is not stored; it always
 * comes from the plugin.
 */
final class AnonymizationProfileStore {

    private static final String PROPERTY = "anonymizationProfiles";
    private static final int MAX_PROFILES = 100;

    private AnonymizationProfileStore() {}

    /** The default profile first, then the custom profiles by name. */
    static List<AnonymizationProfile> list() {
        List<AnonymizationProfile> result = new ArrayList<>();
        result.add(AnonymizationProfiles.withLabels(AnonymizationProfiles.defaultProfile()));
        List<AnonymizationProfile> custom = readCustom();
        custom.sort(Comparator.comparing(p -> p.getName() != null ? p.getName().toLowerCase(Locale.ROOT) : ""));
        for (AnonymizationProfile p : custom) {
            result.add(AnonymizationProfiles.withLabels(p));
        }
        return result;
    }

    static AnonymizationProfile get(String id) {
        if (id == null || id.isEmpty() || AnonymizationProfiles.DEFAULT_PROFILE_ID.equals(id)) {
            return AnonymizationProfiles.defaultProfile();
        }
        for (AnonymizationProfile p : readCustom()) {
            if (id.equals(p.getId())) return p;
        }
        throw new IllegalArgumentException("Anonymization profile not found: " + id);
    }

    /** Creates the profile (no id) or replaces the one with the same id. Returns the stored profile. */
    static synchronized AnonymizationProfile save(AnonymizationProfile profile) {
        if (profile == null) throw new IllegalArgumentException("No profile given");
        if (AnonymizationProfiles.DEFAULT_PROFILE_ID.equals(profile.getId())) {
            throw new IllegalArgumentException("The built-in default profile cannot be changed; save a copy instead");
        }
        List<AnonymizationProfile> custom = readCustom();
        boolean isNew = profile.getId() == null || profile.getId().trim().isEmpty();
        if (isNew) {
            profile.setId(UUID.randomUUID().toString());
        }
        profile.setBuiltIn(false);
        AnonymizationProfiles.validate(profile, true);

        String name = profile.getName();
        for (AnonymizationProfile p : custom) {
            if (!p.getId().equals(profile.getId()) && name.equalsIgnoreCase(p.getName())) {
                throw new IllegalArgumentException("A profile named \"" + name + "\" already exists");
            }
        }
        if (name.equalsIgnoreCase(AnonymizationProfiles.defaultProfile().getName())) {
            throw new IllegalArgumentException("The name \"" + name + "\" is used by the built-in profile");
        }

        boolean replaced = false;
        for (int i = 0; i < custom.size(); i++) {
            if (custom.get(i).getId().equals(profile.getId())) {
                custom.set(i, profile);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            if (!isNew) throw new IllegalArgumentException("Anonymization profile not found: " + profile.getId());
            if (custom.size() >= MAX_PROFILES) {
                throw new IllegalArgumentException("At most " + MAX_PROFILES + " profiles can be stored");
            }
            custom.add(profile);
        }
        writeCustom(custom);
        return AnonymizationProfiles.withLabels(AnonymizationProfiles.copy(profile));
    }

    static synchronized void delete(String id) {
        if (AnonymizationProfiles.DEFAULT_PROFILE_ID.equals(id)) {
            throw new IllegalArgumentException("The built-in default profile cannot be deleted");
        }
        List<AnonymizationProfile> custom = readCustom();
        if (!custom.removeIf(p -> p.getId().equals(id))) {
            throw new IllegalArgumentException("Anonymization profile not found: " + id);
        }
        writeCustom(custom);
    }

    private static List<AnonymizationProfile> readCustom() {
        String json = ConfigurationController.getInstance()
                .getProperty(MessageInspectorServicePlugin.PLUGIN_NAME, PROPERTY);
        List<AnonymizationProfile> list = AnonymizationProfiles.listFromJson(json);
        list.removeIf(p -> p == null || p.getId() == null);
        for (AnonymizationProfile p : list) p.setBuiltIn(false);
        return list;
    }

    private static void writeCustom(List<AnonymizationProfile> custom) {
        for (AnonymizationProfile p : custom) {
            for (AnonymizationProfile.FieldRule fr : p.getFieldRules()) fr.setLabel(null);
        }
        ConfigurationController.getInstance()
                .saveProperty(MessageInspectorServicePlugin.PLUGIN_NAME, PROPERTY, AnonymizationProfiles.toJson(custom));
    }
}
