/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.server;

import java.util.Properties;

import com.mirth.connect.model.ExtensionPermission;
import com.mirth.connect.plugins.ServicePlugin;

public class MessageInspectorServicePlugin implements ServicePlugin {

    public static final String PLUGIN_NAME = "Message Inspector";
    public static final String PERMISSION_ACCESS = "accessInspector";
    public static final String PERMISSION_MANAGE_PROFILES = "manageAnonymizationProfiles";

    @Override
    public String getPluginPointName() {
        return PLUGIN_NAME;
    }

    @Override
    public void init(Properties properties) {
    }

    @Override
    public void start() {
    }

    @Override
    public void stop() {
    }

    @Override
    public void update(Properties properties) {
    }

    @Override
    public Properties getDefaultProperties() {
        return new Properties();
    }

    @Override
    public ExtensionPermission[] getExtensionPermissions() {
        ExtensionPermission accessPerm = new ExtensionPermission(
                PLUGIN_NAME,
                PERMISSION_ACCESS,
                "Access the Message Inspector and anonymize messages",
                new String[] { "accessInspector", "checkAccess", "getFieldDescription",
                        "anonymizeMessage", "getAnonymizationProfiles" },
                new String[] { "Access Inspector", "Check Access", "Get Field Description",
                        "Anonymize HL7 Message", "Get Anonymization Profiles" });

        ExtensionPermission manageProfilesPerm = new ExtensionPermission(
                PLUGIN_NAME,
                PERMISSION_MANAGE_PROFILES,
                "Create, change and delete the shared anonymization profiles",
                new String[] { "checkManageAnonymizationProfiles", "saveAnonymizationProfile",
                        "deleteAnonymizationProfile" },
                new String[] { "Check Manage Anonymization Profiles", "Save Anonymization Profile",
                        "Delete Anonymization Profile" });

        return new ExtensionPermission[] { accessPerm, manageProfilesPerm };
    }
}
