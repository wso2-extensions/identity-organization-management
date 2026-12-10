/*
 * Copyright (c) 2022-2025, WSO2 LLC. (https://www.wso2.com).
 *
 * WSO2 LLC. licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.wso2.carbon.identity.organization.management.application.listener;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang.ArrayUtils;
import org.apache.commons.lang.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.context.PrivilegedCarbonContext;
import org.wso2.carbon.identity.application.common.IdentityApplicationManagementClientException;
import org.wso2.carbon.identity.application.common.IdentityApplicationManagementException;
import org.wso2.carbon.identity.application.common.model.AssociatedRolesConfig;
import org.wso2.carbon.identity.application.common.model.AuthenticationStep;
import org.wso2.carbon.identity.application.common.model.Claim;
import org.wso2.carbon.identity.application.common.model.ClaimConfig;
import org.wso2.carbon.identity.application.common.model.ClaimMapping;
import org.wso2.carbon.identity.application.common.model.FederatedAuthenticatorConfig;
import org.wso2.carbon.identity.application.common.model.IdentityProvider;
import org.wso2.carbon.identity.application.common.model.LocalAndOutboundAuthenticationConfig;
import org.wso2.carbon.identity.application.common.model.LocalAuthenticatorConfig;
import org.wso2.carbon.identity.application.common.model.RoleV2;
import org.wso2.carbon.identity.application.common.model.ServiceProvider;
import org.wso2.carbon.identity.application.common.model.ServiceProviderProperty;
import org.wso2.carbon.identity.application.common.model.script.AuthenticationScriptConfig;
import org.wso2.carbon.identity.application.mgt.ApplicationManagementService;
import org.wso2.carbon.identity.application.mgt.ApplicationMgtUtil;
import org.wso2.carbon.identity.application.mgt.listener.AbstractApplicationMgtListener;
import org.wso2.carbon.identity.application.mgt.listener.ApplicationMgtListener;
import org.wso2.carbon.identity.central.log.mgt.utils.LogConstants;
import org.wso2.carbon.identity.central.log.mgt.utils.LoggerUtils;
import org.wso2.carbon.identity.core.model.IdentityEventListenerConfig;
import org.wso2.carbon.identity.core.util.IdentityTenantUtil;
import org.wso2.carbon.identity.core.util.IdentityUtil;
import org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants;
import org.wso2.carbon.identity.organization.management.application.dao.OrgApplicationMgtDAO;
import org.wso2.carbon.identity.organization.management.application.internal.OrgApplicationMgtDataHolder;
import org.wso2.carbon.identity.organization.management.application.model.MainApplicationDO;
import org.wso2.carbon.identity.organization.management.application.model.SharedApplicationDO;
import org.wso2.carbon.identity.organization.management.application.util.OrgApplicationManagerUtil;
import org.wso2.carbon.identity.organization.management.service.OrganizationManager;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementClientException;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementException;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementServerException;
import org.wso2.carbon.identity.organization.management.service.util.OrganizationManagementUtil;
import org.wso2.carbon.identity.organization.management.service.util.Utils;
import org.wso2.carbon.identity.role.v2.mgt.core.RoleConstants;
import org.wso2.carbon.identity.role.v2.mgt.core.RoleManagementService;
import org.wso2.carbon.identity.role.v2.mgt.core.exception.IdentityRoleManagementException;
import org.wso2.carbon.idp.mgt.IdentityProviderManagementClientException;
import org.wso2.carbon.idp.mgt.IdentityProviderManagementException;
import org.wso2.carbon.idp.mgt.IdpManager;
import org.wso2.carbon.utils.AuditLog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import static java.lang.String.format;
import static java.util.Arrays.stream;
import static org.wso2.carbon.identity.application.common.util.IdentityApplicationConstants.IS_API_BASED_AUTHENTICATION_ENABLED_PROPERTY_NAME;
import static org.wso2.carbon.identity.application.mgt.ApplicationConstants.AUTH_TYPE_DEFAULT;
import static org.wso2.carbon.identity.application.mgt.ApplicationConstants.AUTH_TYPE_FLOW;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.DELETE_FRAGMENT_APPLICATION;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.DELETE_MAIN_APPLICATION;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.DELETE_SHARE_FOR_MAIN_APPLICATION;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.IS_FRAGMENT_APP;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.MAIN_APPLICATION_ID;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.MAIN_APPLICATION_ID_DISPLAY_NAME;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.ORGANIZATION_IDENTIFIER_HANDLER;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.ORGANIZATION_LOGIN_AUTHENTICATOR;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.SHARE_WITH_ALL_CHILDREN;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.UPDATE_SP_METADATA_SHARE_WITH_ALL_CHILDREN;
import static org.wso2.carbon.identity.organization.management.application.util.OrgApplicationManagerUtil.createOrganizationSSOIDP;
import static org.wso2.carbon.identity.organization.management.application.util.OrgApplicationManagerUtil.getDefaultAuthenticationConfig;
import static org.wso2.carbon.identity.organization.management.application.util.OrgApplicationManagerUtil.setShareWithAllChildrenProperty;
import static org.wso2.carbon.identity.organization.management.ext.Constants.DELETING_SHARED_ROLE_IDS;
import static org.wso2.carbon.identity.organization.management.service.constant.OrganizationManagementConstants.ErrorMessages.ERROR_CODE_ERROR_CREATING_ORG_LOGIN_IDP;
import static org.wso2.carbon.identity.organization.management.service.constant.OrganizationManagementConstants.ErrorMessages.ERROR_CODE_ERROR_RETRIEVING_ORGANIZATION_IDP_LIST;
import static org.wso2.carbon.identity.organization.management.service.constant.OrganizationManagementConstants.ErrorMessages.ERROR_CODE_SUB_ORG_CANNOT_CREATE_APP;
import static org.wso2.carbon.identity.organization.management.service.constant.OrganizationManagementConstants.IS_APP_SHARED;
import static org.wso2.carbon.identity.organization.management.service.constant.OrganizationManagementConstants.SUPER_ORG_ID;
import static org.wso2.carbon.identity.organization.management.service.util.Utils.getOrganizationId;
import static org.wso2.carbon.identity.organization.management.service.util.Utils.handleServerException;
import static org.wso2.carbon.identity.organization.management.service.util.Utils.isB2BApplicationRoleSupportEnabled;
import static org.wso2.carbon.identity.organization.management.service.util.Utils.isSubOrganization;

/**
 * Application listener to restrict actions on shared applications and fragment applications.
 */
public class FragmentApplicationMgtListener extends AbstractApplicationMgtListener {

    private static final Log LOG = LogFactory.getLog(FragmentApplicationMgtListener.class);
    private static final String IS_APP_NAME_UPDATED = "isAppNameUpdated";
    private final ExecutorService executorService = Executors.newFixedThreadPool(5);

    @Override
    public int getDefaultOrderId() {

        return 50;
    }

    @Override
    public boolean isEnable() {

        IdentityEventListenerConfig identityEventListenerConfig = IdentityUtil.readEventListenerProperty
                (ApplicationMgtListener.class.getName(), this.getClass().getName());

        if (identityEventListenerConfig == null) {
            return false;
        }

        if (StringUtils.isNotBlank(identityEventListenerConfig.getEnable())) {
            return Boolean.parseBoolean(identityEventListenerConfig.getEnable());
        }
        return false;

    }

    @Override
    public boolean doPreCreateApplication(ServiceProvider serviceProvider, String tenantDomain, String userName)
            throws IdentityApplicationManagementException {

        try {
            boolean isFragmentApp = serviceProvider.getSpProperties() != null &&
                    Arrays.stream(serviceProvider.getSpProperties()).anyMatch(
                            property -> IS_FRAGMENT_APP.equals(property.getName()) &&
                                    Boolean.parseBoolean(property.getValue()));
            if (isFragmentApp) {
                String organizationId = getOrganizationManager().resolveOrganizationId(tenantDomain);
                int organizationDepthInHierarchy =
                        getOrganizationManager().getOrganizationDepthInHierarchy(organizationId);
                if (isSubOrganization(organizationDepthInHierarchy) &&
                        !isSharedAppFromSharingProcess(serviceProvider, tenantDomain)) {
                    throw new IdentityApplicationManagementClientException(
                            ERROR_CODE_SUB_ORG_CANNOT_CREATE_APP.getCode(),
                            ERROR_CODE_SUB_ORG_CANNOT_CREATE_APP.getMessage());
                }
            }
            return true;
        } catch (OrganizationManagementClientException e) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Organization not found for the tenant: " + tenantDomain);
            }
        } catch (OrganizationManagementException e) {
            throw new IdentityApplicationManagementException(
                    "An error occurred while getting depth of the organization", e);
        }
        return true;
    }

    @Override
    public boolean doPreUpdateApplication(ServiceProvider serviceProvider, String tenantDomain,
                                          String userName) throws IdentityApplicationManagementException {

        ServiceProvider existingApplication =
                getApplicationByResourceId(serviceProvider.getApplicationResourceId(), tenantDomain);
        try {
            if (!OrganizationManagementUtil.isOrganization(tenantDomain)) {
                if (existingApplication != null &&
                        !existingApplication.getApplicationName().equals(serviceProvider.getApplicationName())) {
                    IdentityUtil.threadLocalProperties.get().put(IS_APP_NAME_UPDATED, true);
                }
            } else if (!isInternalProcess(tenantDomain)) {
                if (isFragmentApp(existingApplication) &&
                        !existingApplication.getApplicationName().equals(serviceProvider.getApplicationName())) {
                    throw new IdentityApplicationManagementClientException(
                            "Application name modification is not allowed for shared applications.");
                }
            }
        } catch (OrganizationManagementException e) {
            throw new IdentityApplicationManagementException(
                    String.format("Error while resolving the organization for the tenant  %s .", tenantDomain), e);
        }
        /* If the application is a fragment application, only certain configurations are allowed to be updated since
        the organization login authenticator needs some configurations unchanged. Hence, the listener will override
        any configs changes that are required for organization login. */
        if (isFragmentApp(existingApplication)) {
            /* This configuration is inherited from the main application. Hence, it should not be persisted.*/
            serviceProvider.setOrganizationCustomRolesEnabled(false);
            // The main application ID is a read-only property. Hence, it should not be persisted.
            serviceProvider.setSpProperties(removeMainApplicationIdProperty(existingApplication.getSpProperties()));
            serviceProvider.setInboundAuthenticationConfig(existingApplication.getInboundAuthenticationConfig());
            if (!Utils.isAdaptiveAuthEnabledForSharedApps()) {
                LocalAndOutboundAuthenticationConfig localAndOutBoundAuthenticationConfig =
                        serviceProvider.getLocalAndOutBoundAuthenticationConfig();
                if (localAndOutBoundAuthenticationConfig != null &&
                        localAndOutBoundAuthenticationConfig.getAuthenticationScriptConfig() != null) {
                    AuthenticationScriptConfig authenticationScriptConfig =
                            localAndOutBoundAuthenticationConfig.getAuthenticationScriptConfig();
                    if (authenticationScriptConfig.isEnabled() &&
                            !StringUtils.isBlank(authenticationScriptConfig.getContent())) {
                        authenticationScriptConfig.setContent(
                                StringUtils.stripEnd(authenticationScriptConfig.getContent(), null));
                        if (!OrgApplicationManagerUtil.isAdaptiveScriptUnchanged(existingApplication,
                                authenticationScriptConfig)) {
                            if (OrgApplicationManagerUtil.isAdaptiveAuthBlockedByGovernance(tenantDomain)) {
                                throw new IdentityApplicationManagementClientException(
                                        "Authentication script configuration not allowed for shared applications.");
                            }
                        }
                    }
                }
            }
        }

        // Updating the shareWithAllChildren flag of application is blocked.
        if (existingApplication != null
                && !IdentityUtil.threadLocalProperties.get().containsKey(UPDATE_SP_METADATA_SHARE_WITH_ALL_CHILDREN)) {
            Optional<ServiceProviderProperty> shareWithAllChildren =
                    Arrays.stream(existingApplication.getSpProperties())
                            .filter(p -> SHARE_WITH_ALL_CHILDREN.equals(p.getName()))
                            .findFirst();
            shareWithAllChildren.ifPresent(serviceProviderProperty ->
                    setShareWithAllChildrenProperty(serviceProvider,
                            Boolean.parseBoolean(serviceProviderProperty.getValue())));
        }

        try {
            Optional<ServiceProviderProperty> appShared = Arrays.stream(serviceProvider.getSpProperties())
                    .filter(p -> IS_APP_SHARED.equals(p.getName())).findFirst();
            boolean authenticatorConfigured = isOrganizationSSOAuthenticatorConfigured(serviceProvider);
            boolean isOrganizationIdfConfigured = isOrganizationIdentifierHandlerConfigured(serviceProvider);
            if (appShared.isPresent() && !Boolean.parseBoolean(appShared.get().getValue())) {
                if (authenticatorConfigured) {
                    removeOrganizationSSOAuthenticator(serviceProvider);
                } else if (isOrganizationIdfConfigured) {
                    removeOrganizationIdentifierHandler(serviceProvider);
                }
            } else if (appShared.isPresent() && Boolean.parseBoolean(appShared.get().getValue())) {
                if (serviceProvider.isEnhancedOrganizationAuthenticationEnabled() && !isOrganizationIdfConfigured) {
                    addOrganizationIdentifierHandler(serviceProvider);
                } else if (!serviceProvider.isEnhancedOrganizationAuthenticationEnabled() && !authenticatorConfigured) {
                    addOrganizationSSOAuthenticator(serviceProvider, tenantDomain);
                }
            }
            if (serviceProvider.isEnhancedOrganizationAuthenticationEnabled()) {
                if (authenticatorConfigured) {
                    removeOrganizationSSOAuthenticator(serviceProvider);
                }
            } else if (isOrganizationIdfConfigured) {
                removeOrganizationIdentifierHandler(serviceProvider);
            }
        } catch (OrganizationManagementException e) {
            throw new IdentityApplicationManagementException(String.format("Error while resolving the organization " +
                            "SSO authenticator configuration for service provider with ID: %s in tenant:  %s .",
                    serviceProvider.getApplicationResourceId(), tenantDomain), e);
        }

        return super.doPreUpdateApplication(serviceProvider, tenantDomain, userName);
    }

    @Override
    public boolean doPostUpdateApplication(ServiceProvider serviceProvider, String tenantDomain, String userName)
            throws IdentityApplicationManagementException {

        try {
            if (!OrganizationManagementUtil.isOrganization(tenantDomain)) {
                Object isAppNameUpdated = IdentityUtil.threadLocalProperties.get().get(IS_APP_NAME_UPDATED);
                if (isAppNameUpdated != null && (Boolean) isAppNameUpdated) {
                    handleApplicationNameUpdate(serviceProvider.getApplicationResourceId(), tenantDomain, userName,
                            serviceProvider.getApplicationName());
                }
            }
        } catch (OrganizationManagementException e) {
            throw new IdentityApplicationManagementException(
                    String.format("Error while updating the application name related to application %s update.",
                            serviceProvider.getApplicationID()), e);
        } finally {
            IdentityUtil.threadLocalProperties.get().remove(IS_APP_NAME_UPDATED);
        }
        return super.doPostUpdateApplication(serviceProvider, tenantDomain, userName);
    }

    @Override
    public boolean doPostGetServiceProvider(ServiceProvider serviceProvider, String applicationName,
                                            String tenantDomain) throws IdentityApplicationManagementException {

        // If the application is a shared application, updates to the application are allowed
        if (isFragmentApp(serviceProvider)) {
            Optional<MainApplicationDO> mainApplicationDO;
            try {
                String sharedOrgId = getOrganizationManager().resolveOrganizationId(tenantDomain);
                mainApplicationDO = getOrgApplicationMgtDAO()
                        .getMainApplication(serviceProvider.getApplicationResourceId(), sharedOrgId);
                // Add the skip logout consent property to true for the shared application
                serviceProvider.getLocalAndOutBoundAuthenticationConfig().setSkipLogoutConsent(true);
                if (mainApplicationDO.isPresent()) {
                    /* Add User Attribute Section related configurations from the
                    main application to the shared application
                     */
                    String mainApplicationTenantDomain = getOrganizationManager()
                            .resolveTenantDomain(mainApplicationDO.get().getOrganizationId());
                    ServiceProvider mainApplication = getApplicationByResourceId
                            (mainApplicationDO.get().getMainApplicationId(), mainApplicationTenantDomain);
                    ClaimMapping[] filteredClaimMappings =
                            Arrays.stream(mainApplication.getClaimConfig().getClaimMappings())
                                    .filter(claim -> !claim.getLocalClaim().getClaimUri()
                                            .startsWith("http://wso2.org/claims/runtime/"))
                                    .toArray(ClaimMapping[]::new);
                    if (!mainApplication.isEnhancedOrganizationAuthenticationEnabled()) {
                        // Roles related claim mappings should be added mandatory for only legacy organization login.
                        if (isB2BApplicationRoleSupportEnabled()) {
                            // Add application roles to the filtered claim mappings (if any
                            filteredClaimMappings = addApplicationRolesToFilteredClaimMappings(filteredClaimMappings);
                        }
                        // Add roles to the filtered claim mappings.
                        filteredClaimMappings = addRolesClaimToFilteredClaimMappings(filteredClaimMappings);
                    }
                    ClaimConfig claimConfig = new ClaimConfig();
                    claimConfig.setClaimMappings(filteredClaimMappings);
                    claimConfig.setAlwaysSendMappedLocalSubjectId(
                            mainApplication.getClaimConfig().isAlwaysSendMappedLocalSubjectId());
                    claimConfig.setMappedLocalSubjectMandatory(
                            mainApplication.getClaimConfig().isMappedLocalSubjectMandatory());
                    serviceProvider.setClaimConfig(claimConfig);

                    // Set application's associated roles.
                    AssociatedRolesConfig associatedRolesConfigOfMainApp = mainApplication.getAssociatedRolesConfig();
                    if (associatedRolesConfigOfMainApp != null) {
                        if (ApplicationMgtUtil.isOrganizationCustomRolesEnabled(mainApplication,
                                RoleConstants.APPLICATION)) {
                            // Inherited and organization created application roles.
                            serviceProvider.setAssociatedRolesConfig(getAssociatedRolesConfigByRoleAudience(
                                    associatedRolesConfigOfMainApp, serviceProvider.getApplicationResourceId(),
                                    tenantDomain));
                        } else if (ApplicationMgtUtil.isOrganizationCustomRolesEnabled(
                                mainApplication, RoleConstants.ORGANIZATION)) {
                            // All organization roles of the organization, shared and organization created.
                            serviceProvider.setAssociatedRolesConfig(getAssociatedRolesConfigOfOrganizationRoles(
                                    associatedRolesConfigOfMainApp, tenantDomain));
                        } else {
                            AssociatedRolesConfig associatedRolesConfigForSharedApp =
                                    getAssociatedRolesConfigForSharedApp(associatedRolesConfigOfMainApp, tenantDomain);
                            serviceProvider.setAssociatedRolesConfig(associatedRolesConfigForSharedApp);
                        }
                    }
                    // Inherit API based authentication enabled property from the main application.
                    inheritAPIBasedAuthenticationEnabledProperty(mainApplication, serviceProvider);
                    // Inherit Application enabled property from the main application.
                    inheritApplicationEnabledProperty(mainApplication, serviceProvider);
                    inheritDiscoverabilityProperty(mainApplication, serviceProvider);
                    inheritOrganizationCustomRolesProperty(mainApplication, serviceProvider);

                    /*
                    If the shared application doesn't have a configured access URL,
                    inherit it from the main application.
                     */
                    if (StringUtils.isBlank(serviceProvider.getAccessUrl())) {
                        serviceProvider.setAccessUrl(mainApplication.getAccessUrl());
                    }
                    /*
                    Set the application version to inherit parent app version.
                     */
                    serviceProvider.setApplicationVersion(mainApplication.getApplicationVersion());
                    setMainApplicationIdProperty(serviceProvider, mainApplicationDO.get().getMainApplicationId());
                }
            } catch (OrganizationManagementException | IdentityRoleManagementException e) {
                throw new IdentityApplicationManagementException
                        ("Error while retrieving the fragment application details.", e);
            }
        }
        return super.doPostGetServiceProvider(serviceProvider, applicationName, tenantDomain);
    }

    /**
     * If the provided application is a shared app and the main application is set as a discoverable app,
     * inherit that configuration.
     *
     * @param serviceProvider The service provider.
     * @param tenantDomain    The tenant domain.
     * @return True if the operation is successful.
     */
    @Override
    public boolean doPostGetApplicationWithRequiredAttributes(ServiceProvider serviceProvider, String tenantDomain)
            throws IdentityApplicationManagementException {

        try {
            /*
             The application properties are not retrieved unless the advanced configurations are requested. Hence, a
             shared application cannot be identified by them, and the organization custom roles configuration is
             inherited by resolving the main application directly.
            */
            if (ArrayUtils.isEmpty(serviceProvider.getSpProperties())
                    && ApplicationMgtUtil.isOrganizationCustomRolesFeatureEnabled()
                    && OrganizationManagementUtil.isOrganization(tenantDomain)) {
                Optional<MainApplicationDO> mainApplicationDO = getOrgApplicationMgtDAO().getMainApplication(
                        serviceProvider.getApplicationResourceId(),
                        getOrganizationManager().resolveOrganizationId(tenantDomain));
                if (mainApplicationDO.isPresent()) {
                    ServiceProvider mainApplication = getApplicationByResourceId(
                            mainApplicationDO.get().getMainApplicationId(),
                            getOrganizationManager().resolveTenantDomain(mainApplicationDO.get().getOrganizationId()));
                    inheritOrganizationCustomRolesProperty(mainApplication, serviceProvider);
                }
                return true;
            }
            if (!OrganizationManagementUtil.isOrganization(tenantDomain) || !isFragmentApp(serviceProvider)) {
                return true;
            }
            Optional<MainApplicationDO> mainApplicationDO;
            String sharedOrgId = getOrganizationManager().resolveOrganizationId(tenantDomain);
            mainApplicationDO = getOrgApplicationMgtDAO()
                    .getMainApplication(serviceProvider.getApplicationResourceId(), sharedOrgId);
            if (mainApplicationDO.isPresent()) {
                String mainApplicationTenantDomain = getOrganizationManager().resolveTenantDomain(
                        mainApplicationDO.get().getOrganizationId());
                ServiceProvider mainApplication = getApplicationByResourceId(
                        mainApplicationDO.get().getMainApplicationId(), mainApplicationTenantDomain);
                inheritDiscoverabilityProperty(mainApplication, serviceProvider);
                inheritOrganizationCustomRolesProperty(mainApplication, serviceProvider);
                if (StringUtils.isBlank(serviceProvider.getAccessUrl())) {
                    serviceProvider.setAccessUrl(mainApplication.getAccessUrl());
                }
                setMainApplicationIdProperty(serviceProvider, mainApplicationDO.get().getMainApplicationId());
            }
        } catch (OrganizationManagementException e) {
            throw new IdentityApplicationManagementException(
                    "Error while retrieving the fragment application details.", e);
        }
        return true;
    }

    private boolean isFragmentApp(ServiceProvider serviceProvider) {

        return serviceProvider != null && Arrays.stream(serviceProvider.getSpProperties()).anyMatch(
                property -> IS_FRAGMENT_APP.equalsIgnoreCase(property.getName()) &&
                        Boolean.parseBoolean(property.getValue()));
    }

    private void inheritDiscoverabilityProperty(ServiceProvider mainApplication, ServiceProvider sharedApplication) {

        sharedApplication.setDiscoverable(mainApplication.isDiscoverable() || sharedApplication.isDiscoverable());
    }

    private void inheritAPIBasedAuthenticationEnabledProperty(ServiceProvider mainApplication,
                                                              ServiceProvider sharedApplication) {

        /*
         If the main application's IS_API_BASED_AUTHENTICATION_ENABLED_PROPERTY_NAME property is set to true,
         shared app inherit the value.
         */
        if (!Arrays.stream(mainApplication.getSpProperties())
                .anyMatch(p -> IS_API_BASED_AUTHENTICATION_ENABLED_PROPERTY_NAME.equalsIgnoreCase(
                        p.getName()) && Boolean.parseBoolean(p.getValue()))) {
            return;
        }
        ServiceProviderProperty[] properties = sharedApplication.getSpProperties();
        // Check if there is any property with the name "isAPIBasedAuthenticationEnabled".
        boolean isPropertyFound = Arrays.stream(properties)
                .anyMatch(p -> IS_API_BASED_AUTHENTICATION_ENABLED_PROPERTY_NAME.equalsIgnoreCase(
                        p.getName()));

        if (!isPropertyFound) {
            // If there is no such property, add a new one and set it to true.
            ServiceProviderProperty newProperty = new ServiceProviderProperty();
            newProperty.setName(IS_API_BASED_AUTHENTICATION_ENABLED_PROPERTY_NAME);
            newProperty.setValue("true");

            ServiceProviderProperty[] updatedProperties =
                    Arrays.copyOf(properties, properties.length + 1);
            updatedProperties[properties.length] = newProperty;
            sharedApplication.setSpProperties(updatedProperties);
        } else {
            // If the property exists, find it and update its value to true.
            for (ServiceProviderProperty p : properties) {
                if (IS_API_BASED_AUTHENTICATION_ENABLED_PROPERTY_NAME.equalsIgnoreCase(p.getName())) {
                    p.setValue("true");
                    break;
                }
            }
            sharedApplication.setSpProperties(properties);
            sharedApplication.setAPIBasedAuthenticationEnabled(mainApplication.isAPIBasedAuthenticationEnabled());
        }
    }

    /**
     * Set the main application ID as an SP property of the shared application, if enabled.
     *
     * @param sharedApplication The shared application.
     * @param mainApplicationId The main application ID.
     */
    private void setMainApplicationIdProperty(ServiceProvider sharedApplication, String mainApplicationId) {

        if (!Utils.isMainApplicationIdEnabledForSharedApps() || StringUtils.isBlank(mainApplicationId)) {
            return;
        }
        ServiceProviderProperty mainApplicationIdProperty = new ServiceProviderProperty();
        mainApplicationIdProperty.setName(MAIN_APPLICATION_ID);
        mainApplicationIdProperty.setDisplayName(MAIN_APPLICATION_ID_DISPLAY_NAME);
        mainApplicationIdProperty.setValue(mainApplicationId);

        List<ServiceProviderProperty> properties =
                new ArrayList<>(Arrays.asList(removeMainApplicationIdProperty(sharedApplication.getSpProperties())));
        properties.add(mainApplicationIdProperty);
        sharedApplication.setSpProperties(properties.toArray(new ServiceProviderProperty[0]));
    }

    /**
     * Remove the main application ID property from the given SP properties.
     *
     * @param properties The SP properties.
     * @return The SP properties without the main application ID property.
     */
    private ServiceProviderProperty[] removeMainApplicationIdProperty(ServiceProviderProperty[] properties) {

        if (properties == null) {
            return new ServiceProviderProperty[0];
        }
        return Arrays.stream(properties)
                .filter(p -> p == null || !MAIN_APPLICATION_ID.equals(p.getName()))
                .toArray(ServiceProviderProperty[]::new);
    }

    private void inheritApplicationEnabledProperty(ServiceProvider mainApplication, ServiceProvider sharedApplication) {

        sharedApplication.setApplicationEnabled(mainApplication.isApplicationEnabled());
    }

    /**
     * Inherit whether the organization can create custom application roles for the shared application, from the
     * main application. The configuration is not persisted for the shared application.
     *
     * @param mainApplication   Main application.
     * @param sharedApplication Shared application.
     */
    private void inheritOrganizationCustomRolesProperty(ServiceProvider mainApplication,
                                                        ServiceProvider sharedApplication) {

        sharedApplication.setOrganizationCustomRolesEnabled(
                ApplicationMgtUtil.isOrganizationCustomRolesEnabled(mainApplication, RoleConstants.APPLICATION));
    }

    /**
     * Add roles claim mapping to the filtered claim mappings.
     *
     * @param filteredClaimMappings ClaimMappings array be used to add roles claim mapping.
     * @return ClaimMappings array with roles claim mapping.
     */
    private ClaimMapping[] addRolesClaimToFilteredClaimMappings(ClaimMapping[] filteredClaimMappings) {

        if (filteredClaimMappings == null) {
            return null;
        }
        for (ClaimMapping claimMapping : filteredClaimMappings) {
            if (OrgApplicationMgtConstants.ROLES_CLAIM_URI.equals(claimMapping.getLocalClaim().getClaimUri())) {
                // Return original array if the claim already exists.
                return filteredClaimMappings;
            }
        }
        ClaimMapping roleClaimMapping = new ClaimMapping();
        Claim localRoleClaim = new Claim();
        localRoleClaim.setClaimUri(OrgApplicationMgtConstants.ROLES_CLAIM_URI);
        Claim fedRoleClaim = new Claim();
        fedRoleClaim.setClaimUri(OrgApplicationMgtConstants.ROLES_CLAIM_URI);
        roleClaimMapping.setLocalClaim(localRoleClaim);
        roleClaimMapping.setRemoteClaim(fedRoleClaim);
        roleClaimMapping.setRequested(true);

        ClaimMapping[] claimMappings = new ClaimMapping[filteredClaimMappings.length + 1];
        System.arraycopy(filteredClaimMappings, 0, claimMappings, 0, filteredClaimMappings.length);
        claimMappings[filteredClaimMappings.length] = roleClaimMapping;
        // Return the updated array.
        return claimMappings;
    }

    private AssociatedRolesConfig getAssociatedRolesConfigForSharedApp(
            AssociatedRolesConfig associatedRolesConfigOfMainApp, String tenantDomainOfSharedApp)
            throws IdentityRoleManagementException {

        String allowedAudience = associatedRolesConfigOfMainApp.getAllowedAudience();
        RoleV2[] mainAppRoles = associatedRolesConfigOfMainApp.getRoles();
        List<RoleV2> mainappRoleList = Arrays.asList(mainAppRoles);
        AssociatedRolesConfig associatedRolesConfigForSharedApp = new AssociatedRolesConfig();
        associatedRolesConfigForSharedApp.setAllowedAudience(allowedAudience);
        List<String> mainAppRoleIds =
                mainappRoleList.stream().map(RoleV2::getId).collect(Collectors.toList());
        Map<String, String> mainRoleToSharedRoleMappingsBySubOrg =
                getRoleManagementServiceV2().getMainRoleToSharedRoleMappingsBySubOrg(mainAppRoleIds,
                        tenantDomainOfSharedApp);

        RoleV2[] associatedRolesOfSharedApp = mainRoleToSharedRoleMappingsBySubOrg.entrySet().stream()
                .map(entry -> {
                    String sharedRoleId = entry.getValue();
                    String mainRoleId = entry.getKey();

                    // Find the main role by ID and retrieve its name.
                    String mainRoleName = mainappRoleList.stream()
                            .filter(role -> role.getId().equals(mainRoleId))
                            .findFirst()
                            .map(RoleV2::getName)
                            .orElse(null);

                    RoleV2 sharedRole = new RoleV2();
                    sharedRole.setId(sharedRoleId);
                    sharedRole.setName(mainRoleName);
                    return sharedRole;
                })
                .toArray(RoleV2[]::new);

        associatedRolesConfigForSharedApp.setRoles(associatedRolesOfSharedApp);
        return associatedRolesConfigForSharedApp;
    }

    /**
     * Get the associated roles config of the shared application, where the roles are the application audience roles
     * of the shared application in its organization. This includes the roles inherited from the main application
     * and the roles created by the organization.
     *
     * @param associatedRolesConfigOfMainApp Associated roles config of the main application.
     * @param sharedAppId                    ID of the shared application.
     * @param tenantDomainOfSharedApp        Tenant domain of the shared application.
     * @return Associated roles config of the shared application.
     * @throws IdentityRoleManagementException If an error occurs while retrieving the roles of the shared application.
     */
    private AssociatedRolesConfig getAssociatedRolesConfigByRoleAudience(
            AssociatedRolesConfig associatedRolesConfigOfMainApp, String sharedAppId, String tenantDomainOfSharedApp)
            throws IdentityRoleManagementException {

        AssociatedRolesConfig associatedRolesConfigForSharedApp = new AssociatedRolesConfig();
        associatedRolesConfigForSharedApp.setAllowedAudience(associatedRolesConfigOfMainApp.getAllowedAudience());
        associatedRolesConfigForSharedApp.setRoles(OrgApplicationManagerUtil.getRolesOfSharedApplication(
                sharedAppId, tenantDomainOfSharedApp).toArray(new RoleV2[0]));
        return associatedRolesConfigForSharedApp;
    }

    /**
     * Get the associated roles config of the shared application, where the roles are all the organization audience
     * roles of the shared application's organization. This includes the roles shared from the main application's
     * organization and the roles created by the organization.
     *
     * @param associatedRolesConfigOfMainApp Associated roles config of the main application.
     * @param tenantDomainOfSharedApp        Tenant domain of the shared application.
     * @return Associated roles config of the shared application.
     * @throws IdentityRoleManagementException If an error occurs while retrieving the organization roles.
     */
    private AssociatedRolesConfig getAssociatedRolesConfigOfOrganizationRoles(
            AssociatedRolesConfig associatedRolesConfigOfMainApp, String tenantDomainOfSharedApp)
            throws IdentityRoleManagementException {

        AssociatedRolesConfig associatedRolesConfigForSharedApp = new AssociatedRolesConfig();
        associatedRolesConfigForSharedApp.setAllowedAudience(associatedRolesConfigOfMainApp.getAllowedAudience());
        associatedRolesConfigForSharedApp.setRoles(OrgApplicationManagerUtil.getOrganizationRoles(
                tenantDomainOfSharedApp).toArray(new RoleV2[0]));
        return associatedRolesConfigForSharedApp;
    }

    @Override
    public boolean doPreDeleteApplication(String applicationName, String tenantDomain, String userName)
            throws IdentityApplicationManagementException {

        ServiceProvider application = getApplicationByName(applicationName, tenantDomain);
        if (application == null) {
            return false;
        }
        String organizationId;
        try {
            organizationId = getOrganizationManager().resolveOrganizationId(tenantDomain);
            if (organizationId == null) {
                organizationId = SUPER_ORG_ID;
            }
        } catch (OrganizationManagementException e) {
            throw new IdentityApplicationManagementClientException(
                    String.format("Error retrieving organization ID for tenant '%s'.", tenantDomain), e
            );
        }

        // If the application is a fragment application and the main application is shared with all its descendants,
        // the application can be deleted only if the main application is being deleted or if main application delete
        // sharing with all organizations.
        if (Arrays.stream(application.getSpProperties())
                .anyMatch(p -> IS_FRAGMENT_APP.equalsIgnoreCase(p.getName()) && Boolean.parseBoolean(p.getValue()))) {
            Optional<SharedApplicationDO> sharedApplicationDO;
            try {
                sharedApplicationDO = getOrgApplicationMgtDAO().getSharedApplication(application.getApplicationID(),
                        organizationId);
                if (sharedApplicationDO.isPresent()) {
                    if (IdentityUtil.threadLocalProperties.get().containsKey(DELETE_MAIN_APPLICATION) ||
                            IdentityUtil.threadLocalProperties.get().containsKey(DELETE_SHARE_FOR_MAIN_APPLICATION) ||
                            (!sharedApplicationDO.get().shareWithAllChildren() &&
                                    IdentityUtil.threadLocalProperties.get()
                                            .containsKey(DELETE_FRAGMENT_APPLICATION))) {
                        return true;
                    }
                    throw new IdentityApplicationManagementClientException(
                            format("Cannot delete shared application with resource id: %s. Delete is allowed " +
                                    "only when the main application is deleted, or its sharing is revoked.",
                                    application.getApplicationResourceId()));
                }
            } catch (OrganizationManagementException e) {
                throw new IdentityApplicationManagementException(
                        format("Unable to delete fragment application with resource id: %s ",
                                application.getApplicationResourceId()));
            }
        }
        try {
            // If an application has fragment applications, delete all its fragment applications.
            if (getOrgApplicationMgtDAO().hasFragments(application.getApplicationResourceId())) {
                List<SharedApplicationDO> sharedApplications = getOrgApplicationMgtDAO().getSharedApplications(
                        organizationId, application.getApplicationResourceId());
                IdentityUtil.threadLocalProperties.get().put(DELETE_MAIN_APPLICATION, true);
                String username = PrivilegedCarbonContext.getThreadLocalCarbonContext().getUsername();
                for (SharedApplicationDO sharedApplicationDO : sharedApplications) {
                    Object previousDeletingSharedRoleIds =
                            IdentityUtil.threadLocalProperties.get().get(DELETING_SHARED_ROLE_IDS);
                    try {
                        String sharedAppTenantDomain =
                                getOrganizationManager().resolveTenantDomain(sharedApplicationDO.getOrganizationId());
                        PrivilegedCarbonContext.startTenantFlow();
                        PrivilegedCarbonContext.getThreadLocalCarbonContext()
                                .setTenantDomain(sharedAppTenantDomain, true);
                        // Set the request initiator as the downstream application deletion request initiator.
                        PrivilegedCarbonContext.getThreadLocalCarbonContext().setUsername(username);
                        // The shared roles are deleted along with the shared application.
                        OrgApplicationManagerUtil.markSharedApplicationRolesForDeletion(
                                sharedApplicationDO.getFragmentApplicationId(), sharedAppTenantDomain);
                        getApplicationMgtService().deleteApplication(application.getApplicationName(),
                                sharedAppTenantDomain, username);
                    } finally {
                        PrivilegedCarbonContext.endTenantFlow();
                        OrgApplicationManagerUtil.restoreThreadLocalProperty(DELETING_SHARED_ROLE_IDS,
                                previousDeletingSharedRoleIds);
                    }
                }
            }
        } catch (OrganizationManagementException e) {
            throw new IdentityApplicationManagementException("Error in validating the application for deletion.", e);
        } finally {
            IdentityUtil.threadLocalProperties.get().remove(DELETE_MAIN_APPLICATION);
        }

        return super.doPreDeleteApplication(applicationName, tenantDomain, userName);
    }

    private ServiceProvider getApplicationByResourceId(String applicationResourceId, String tenantDomain)
            throws IdentityApplicationManagementException {

        return getApplicationMgtService().getApplicationByResourceId(applicationResourceId, tenantDomain);
    }

    private ServiceProvider getApplicationByName(String name, String tenantDomain)
            throws IdentityApplicationManagementException {

        return getApplicationMgtService().getServiceProvider(name, tenantDomain);
    }

    private ApplicationManagementService getApplicationMgtService() {

        return OrgApplicationMgtDataHolder.getInstance().getApplicationManagementService();
    }

    private OrgApplicationMgtDAO getOrgApplicationMgtDAO() {

        return OrgApplicationMgtDataHolder.getInstance().getOrgApplicationMgtDAO();
    }

    private OrganizationManager getOrganizationManager() {

        return OrgApplicationMgtDataHolder.getInstance().getOrganizationManager();
    }

    private RoleManagementService getRoleManagementServiceV2() {

        return OrgApplicationMgtDataHolder.getInstance().getRoleManagementServiceV2();
    }

    /**
     * Add application roles claim mapping to the filtered claim mappings.
     *
     * @param filteredClaimMappings ClaimMappings array be used to add application roles claim mapping.
     * @return ClaimMappings array with application roles claim mapping.
     */
    private ClaimMapping[] addApplicationRolesToFilteredClaimMappings(ClaimMapping[] filteredClaimMappings) {

        if (filteredClaimMappings == null) {
            return filteredClaimMappings;
        }
        for (ClaimMapping claimMapping : filteredClaimMappings) {
            if (OrgApplicationMgtConstants.APP_ROLES_CLAIM_URI.equals(claimMapping.getLocalClaim().getClaimUri())) {
                return filteredClaimMappings;  // Return original array if the claim already exists
            }
        }
        ClaimMapping appRoleClaimMapping = new ClaimMapping();
        Claim localAppRoleClaim = new Claim();
        localAppRoleClaim.setClaimUri(OrgApplicationMgtConstants.APP_ROLES_CLAIM_URI);
        Claim fedAppRoleClaim = new Claim();
        fedAppRoleClaim.setClaimUri(OrgApplicationMgtConstants.APP_ROLES_CLAIM_URI);
        appRoleClaimMapping.setLocalClaim(localAppRoleClaim);
        appRoleClaimMapping.setRemoteClaim(fedAppRoleClaim);
        appRoleClaimMapping.setRequested(true);

        ClaimMapping[] claimMappings = new ClaimMapping[filteredClaimMappings.length + 1];
        System.arraycopy(filteredClaimMappings, 0, claimMappings, 0, filteredClaimMappings.length);
        claimMappings[filteredClaimMappings.length] = appRoleClaimMapping;

        return claimMappings;  // Return the updated array
    }

    /**
     * Check whether the service provider app is a shared application for a sub-organization by an internal process.
     * In that process, the isFragmentApp attribute is set to true, and request initiated tenant domain and the
     * service provider belonging tenant domain would be different.
     *
     * @param serviceProvider The service provider app which is going to be provisioned.
     * @param tenantDomain    The tenant domain which the service provider app is belongs to.
     * @return True if app is shared by an internal process of Asgardeo for sharing apps to sub organizations.
     */
    private boolean isSharedAppFromSharingProcess(ServiceProvider serviceProvider, String tenantDomain) {

        return serviceProvider.getSpProperties() != null && Arrays.stream(serviceProvider.getSpProperties())
                .anyMatch(property -> IS_FRAGMENT_APP.equals(property.getName()) &&
                        Boolean.parseBoolean(property.getValue())) &&
                !StringUtils.equals(IdentityTenantUtil.getTenantDomainFromContext(), tenantDomain);
    }

    /**
     * Check whether the application name update for a sub-organization by an internal process.
     * In that process, request initiated tenant domain and the service provider belonging tenant domain would be
     * different.
     *
     * @param tenantDomain The tenant domain which the service provider app is belongs to.
     * @return True if the request initiated by an internal process.
     */
    private boolean isInternalProcess(String tenantDomain) {

        return !StringUtils.equals(IdentityTenantUtil.getTenantDomainFromContext(), tenantDomain);
    }

    /**
     * Update the application names of fragment applications of the given main application.
     *
     * @param applicationId          The application id of the main application.
     * @param tenantDomain           The tenant domain which the service provider app is belongs to.
     * @param username               The username of the user who initiated the update.
     * @param updatedApplicationName The updated application name.
     */
    private void handleApplicationNameUpdate(String applicationId, String tenantDomain, String username,
                                             String updatedApplicationName) throws OrganizationManagementException {

        String mainAppOrgId = getOrganizationManager().resolveOrganizationId(tenantDomain);
        List<SharedApplicationDO>
                sharedApplications = getOrgApplicationMgtDAO().getSharedApplications(mainAppOrgId, applicationId);
        if (CollectionUtils.isEmpty(sharedApplications)) {
            return;
        }
        for (SharedApplicationDO sharedApplication : sharedApplications) {
            String sharedAppOrgId = sharedApplication.getOrganizationId();
            String sharedAppId = sharedApplication.getFragmentApplicationId();
            CompletableFuture.runAsync(() -> {
                try {
                    updateFragmentApplication(sharedAppOrgId, sharedAppId, updatedApplicationName, username);
                } catch (IdentityApplicationManagementException | OrganizationManagementException e) {
                    if (e instanceof IdentityApplicationManagementException &&
                            OrgApplicationMgtConstants.APPLICATION_ALREADY_EXISTS_ERROR_CODE.equals((
                                    (IdentityApplicationManagementException) e).getErrorCode())) {
                        AuditLog.AuditLogBuilder auditLogBuilder = new AuditLog.AuditLogBuilder(
                                IdentityUtil.getInitiatorId(username, tenantDomain),
                                LoggerUtils.Target.User.name(),
                                updatedApplicationName,
                                LoggerUtils.Target.Application.name(),
                                LogConstants.ApplicationManagement.UPDATE_APPLICATION_ACTION)
                                .data(buildAuditData(updatedApplicationName, sharedAppOrgId, updatedApplicationName,
                                        sharedAppId, "Application name conflict."));
                        LoggerUtils.triggerAuditLogEvent(auditLogBuilder, true);
                        LOG.warn(String.format(
                                "Updated application name '%s' already exists in organization with ID: %s.",
                                updatedApplicationName, sharedAppOrgId));
                    } else {
                        LOG.error(String.format("Error updating application: %s in organization: %s",
                                applicationId, sharedAppOrgId), e);
                    }
                }
            }, executorService);
        }
    }

    private void updateFragmentApplication(String sharedAppOrgId, String fragmentApplicationId,
                                           String updatedApplicationName, String username)
            throws OrganizationManagementException, IdentityApplicationManagementException {

        try {
            String sharedAppTenantDomain = getOrganizationManager().resolveTenantDomain(sharedAppOrgId);
            PrivilegedCarbonContext.startTenantFlow();
            PrivilegedCarbonContext.getThreadLocalCarbonContext().setTenantDomain(sharedAppTenantDomain, true);
            ServiceProvider fragmentApp = getApplicationMgtService().getApplicationByResourceId(
                    fragmentApplicationId, sharedAppTenantDomain);
            fragmentApp.setApplicationName(updatedApplicationName);
            getApplicationMgtService().updateApplicationByResourceId(
                    fragmentApplicationId, fragmentApp, sharedAppTenantDomain, username);
        } finally {
            PrivilegedCarbonContext.endTenantFlow();
        }
    }

    private void removeOrganizationSSOAuthenticator(ServiceProvider rootApplication) 
            throws OrganizationManagementServerException {

        LocalAndOutboundAuthenticationConfig outboundAuthenticationConfig =
                rootApplication.getLocalAndOutBoundAuthenticationConfig();
        AuthenticationStep[] authSteps = outboundAuthenticationConfig.getAuthenticationSteps();

        AuthenticationStep first = new AuthenticationStep();
        if (ArrayUtils.isNotEmpty(authSteps)) {
            AuthenticationStep exist = authSteps[0];
            first.setStepOrder(exist.getStepOrder());
            first.setSubjectStep(exist.isSubjectStep());
            first.setAttributeStep(exist.isAttributeStep());
            first.setFederatedIdentityProviders(exist.getFederatedIdentityProviders());
            first.setLocalAuthenticatorConfigs(exist.getLocalAuthenticatorConfigs());
        }

        AuthenticationStep[] newAuthSteps = ArrayUtils.isNotEmpty(authSteps) ? authSteps.clone() :
                new AuthenticationStep[1];
        List<IdentityProvider> identityProviderList = new ArrayList<>();
        for (IdentityProvider identityProvider : first.getFederatedIdentityProviders()) {
            FederatedAuthenticatorConfig federatedAuthenticatorConfig =
                    identityProvider.getDefaultAuthenticatorConfig();
            if (!ORGANIZATION_LOGIN_AUTHENTICATOR.equals(federatedAuthenticatorConfig.getName())) {
                identityProviderList.add(identityProvider);
            }
        }
        IdentityProvider[] identityProviders = identityProviderList.toArray(new IdentityProvider[0]);

        first.setFederatedIdentityProviders(identityProviders);

        // Check if any authenticators remain after removing organization SSO
        boolean hasLocalAuthenticators = first.getLocalAuthenticatorConfigs() != null && 
                first.getLocalAuthenticatorConfigs().length > 0;
        boolean hasFederatedAuthenticators = identityProviders.length > 0;
        
        // If no authenticators remain, add default authentication as fallback
        if (!hasLocalAuthenticators && !hasFederatedAuthenticators) {
            LocalAndOutboundAuthenticationConfig defaultAuthConfig = getDefaultAuthenticationConfig();
            if (defaultAuthConfig != null && ArrayUtils.isNotEmpty(defaultAuthConfig.getAuthenticationSteps())) {
                AuthenticationStep defaultStep = defaultAuthConfig.getAuthenticationSteps()[0];
                first.setLocalAuthenticatorConfigs(defaultStep.getLocalAuthenticatorConfigs());
            } else {
                throw new OrganizationManagementServerException(
                        "Unable to retrieve default authentication configuration for fallback.",
                        "Error retrieving default authentication config.");
            }
        }

        newAuthSteps[0] = first;
        outboundAuthenticationConfig.setAuthenticationSteps(newAuthSteps);
        rootApplication.setLocalAndOutBoundAuthenticationConfig(outboundAuthenticationConfig);
    }

    private void addOrganizationSSOAuthenticator(ServiceProvider rootApplication, String tenantDomain)
            throws OrganizationManagementServerException, OrganizationManagementClientException {

        LocalAndOutboundAuthenticationConfig outboundAuthenticationConfig =
                rootApplication.getLocalAndOutBoundAuthenticationConfig();
        AuthenticationStep[] authSteps = outboundAuthenticationConfig.getAuthenticationSteps();

        if (StringUtils.equalsIgnoreCase(outboundAuthenticationConfig.getAuthenticationType(), AUTH_TYPE_DEFAULT)) {
            LocalAndOutboundAuthenticationConfig defaultAuthenticationConfig = getDefaultAuthenticationConfig();
            if (defaultAuthenticationConfig != null) {
                authSteps = defaultAuthenticationConfig.getAuthenticationSteps();
            }
            // Change the authType to flow, since we are adding organization login authenticator.
            LocalAndOutboundAuthenticationConfig tempOutboundAuthenticationConfig =
                    new LocalAndOutboundAuthenticationConfig();
            tempOutboundAuthenticationConfig.setUseUserstoreDomainInLocalSubjectIdentifier(outboundAuthenticationConfig
                    .isUseUserstoreDomainInLocalSubjectIdentifier());
            tempOutboundAuthenticationConfig.setUseTenantDomainInLocalSubjectIdentifier(outboundAuthenticationConfig
                    .isUseTenantDomainInLocalSubjectIdentifier());
            tempOutboundAuthenticationConfig.setSkipConsent(outboundAuthenticationConfig.isSkipConsent());
            tempOutboundAuthenticationConfig.setSkipLogoutConsent(outboundAuthenticationConfig.isSkipLogoutConsent());
            outboundAuthenticationConfig = tempOutboundAuthenticationConfig;
            outboundAuthenticationConfig.setAuthenticationType(AUTH_TYPE_FLOW);
        }

        AuthenticationStep first = new AuthenticationStep();
        if (ArrayUtils.isNotEmpty(authSteps)) {
            AuthenticationStep exist = authSteps[0];
            first.setStepOrder(exist.getStepOrder());
            first.setSubjectStep(exist.isSubjectStep());
            first.setAttributeStep(exist.isAttributeStep());
            first.setFederatedIdentityProviders(exist.getFederatedIdentityProviders());
            first.setLocalAuthenticatorConfigs(exist.getLocalAuthenticatorConfigs());
        }

        AuthenticationStep[] newAuthSteps =
                ArrayUtils.isNotEmpty(authSteps) ? authSteps.clone() : new AuthenticationStep[1];

        IdentityProvider[] idps;
        try {
            idps = getApplicationManagementService().getAllIdentityProviders(tenantDomain);
        } catch (IdentityApplicationManagementException e) {
            throw handleServerException(ERROR_CODE_ERROR_RETRIEVING_ORGANIZATION_IDP_LIST, e, getOrganizationId());
        }
        Optional<IdentityProvider> maybeOrganizationIDP = stream(idps).filter(this::isOrganizationLoginIDP).findFirst();
        IdentityProvider identityProvider;
        try {
            identityProvider = maybeOrganizationIDP.isPresent() ? maybeOrganizationIDP.get() :
                    getIdentityProviderManager().addIdPWithResourceId
                            (createOrganizationSSOIDP(), tenantDomain);
        } catch (IdentityProviderManagementClientException e) {
            throw new OrganizationManagementClientException(e.getMessage(), e.getMessage(), e.getErrorCode());
        } catch (IdentityProviderManagementException e) {
            throw handleServerException(ERROR_CODE_ERROR_CREATING_ORG_LOGIN_IDP, e, getOrganizationId());
        }

        first.setFederatedIdentityProviders((IdentityProvider[]) ArrayUtils.addAll(first
                .getFederatedIdentityProviders(), new IdentityProvider[]{identityProvider}));
        newAuthSteps[0] = first;
        outboundAuthenticationConfig.setAuthenticationSteps(newAuthSteps);
        rootApplication.setLocalAndOutBoundAuthenticationConfig(outboundAuthenticationConfig);
    }

    private boolean isOrganizationSSOAuthenticatorConfigured(ServiceProvider rootApplication) {

        AuthenticationStep[] authSteps = rootApplication.getLocalAndOutBoundAuthenticationConfig()
                .getAuthenticationSteps();
        if (ArrayUtils.isNotEmpty(authSteps)) {
            AuthenticationStep exist = authSteps[0];
            return exist != null && exist.getFederatedIdentityProviders() != null &&
                    stream(exist.getFederatedIdentityProviders()).map(IdentityProvider::getDefaultAuthenticatorConfig)
                            .anyMatch(auth -> auth != null && ORGANIZATION_LOGIN_AUTHENTICATOR.equals(auth.getName()));
        }
        return false;
    }

    private void addOrganizationIdentifierHandler(ServiceProvider rootApplication)
            throws OrganizationManagementServerException, OrganizationManagementClientException {

        LocalAndOutboundAuthenticationConfig outboundAuthenticationConfig =
                rootApplication.getLocalAndOutBoundAuthenticationConfig();
        AuthenticationStep[] authSteps = outboundAuthenticationConfig.getAuthenticationSteps();

        if (StringUtils.equalsIgnoreCase(outboundAuthenticationConfig.getAuthenticationType(), AUTH_TYPE_DEFAULT)) {
            LocalAndOutboundAuthenticationConfig defaultAuthenticationConfig = getDefaultAuthenticationConfig();
            if (defaultAuthenticationConfig != null) {
                authSteps = defaultAuthenticationConfig.getAuthenticationSteps();
            }
            LocalAndOutboundAuthenticationConfig tempOutboundAuthenticationConfig =
                    new LocalAndOutboundAuthenticationConfig();
            tempOutboundAuthenticationConfig.setUseUserstoreDomainInLocalSubjectIdentifier(outboundAuthenticationConfig
                    .isUseUserstoreDomainInLocalSubjectIdentifier());
            tempOutboundAuthenticationConfig.setUseTenantDomainInLocalSubjectIdentifier(outboundAuthenticationConfig
                    .isUseTenantDomainInLocalSubjectIdentifier());
            tempOutboundAuthenticationConfig.setSkipConsent(outboundAuthenticationConfig.isSkipConsent());
            tempOutboundAuthenticationConfig.setSkipLogoutConsent(outboundAuthenticationConfig.isSkipLogoutConsent());
            outboundAuthenticationConfig = tempOutboundAuthenticationConfig;
            outboundAuthenticationConfig.setAuthenticationType(AUTH_TYPE_FLOW);
        }

        AuthenticationStep first = new AuthenticationStep();
        if (ArrayUtils.isNotEmpty(authSteps)) {
            AuthenticationStep exist = authSteps[0];
            first.setStepOrder(exist.getStepOrder());
            first.setSubjectStep(exist.isSubjectStep());
            first.setAttributeStep(exist.isAttributeStep());
            first.setFederatedIdentityProviders(exist.getFederatedIdentityProviders());
            first.setLocalAuthenticatorConfigs(exist.getLocalAuthenticatorConfigs());
        }

        AuthenticationStep[] newAuthSteps =
                ArrayUtils.isNotEmpty(authSteps) ? authSteps.clone() : new AuthenticationStep[1];

        LocalAuthenticatorConfig identityHandlerAuthenticator = new LocalAuthenticatorConfig();
        identityHandlerAuthenticator.setName(ORGANIZATION_IDENTIFIER_HANDLER);
        identityHandlerAuthenticator.setEnabled(true);
        first.setLocalAuthenticatorConfigs((LocalAuthenticatorConfig[]) ArrayUtils.addAll(
                first.getLocalAuthenticatorConfigs(),
                new LocalAuthenticatorConfig[]{identityHandlerAuthenticator}));
        newAuthSteps[0] = first;
        outboundAuthenticationConfig.setAuthenticationSteps(newAuthSteps);
        rootApplication.setLocalAndOutBoundAuthenticationConfig(outboundAuthenticationConfig);
    }

    private void removeOrganizationIdentifierHandler(ServiceProvider rootApplication) {

        LocalAndOutboundAuthenticationConfig outboundAuthenticationConfig =
                rootApplication.getLocalAndOutBoundAuthenticationConfig();
        AuthenticationStep[] authSteps = outboundAuthenticationConfig.getAuthenticationSteps();

        AuthenticationStep first = new AuthenticationStep();
        if (ArrayUtils.isNotEmpty(authSteps)) {
            AuthenticationStep exist = authSteps[0];
            first.setStepOrder(exist.getStepOrder());
            first.setSubjectStep(exist.isSubjectStep());
            first.setAttributeStep(exist.isAttributeStep());
            first.setFederatedIdentityProviders(exist.getFederatedIdentityProviders());
            first.setLocalAuthenticatorConfigs(exist.getLocalAuthenticatorConfigs());
        }

        AuthenticationStep[] newAuthSteps =
                ArrayUtils.isNotEmpty(authSteps) ? authSteps.clone() : new AuthenticationStep[1];
        List<LocalAuthenticatorConfig> authenticatorList = new ArrayList<>();
        if (ArrayUtils.isNotEmpty(first.getLocalAuthenticatorConfigs())) {
            for (LocalAuthenticatorConfig localAuthenticatorConfig : first.getLocalAuthenticatorConfigs()) {
                if (!ORGANIZATION_IDENTIFIER_HANDLER.equals(localAuthenticatorConfig.getName())) {
                    authenticatorList.add(localAuthenticatorConfig);
                }
            }
        }
        first.setLocalAuthenticatorConfigs(authenticatorList.toArray(new LocalAuthenticatorConfig[0]));
        AuthenticationStep[] finalAuthSteps;
        boolean firstStepEmpty = authenticatorList.isEmpty() &&
                ArrayUtils.isEmpty(first.getFederatedIdentityProviders());
        if (firstStepEmpty) {
            // Remove the now-empty first step; shift remaining steps down.
            finalAuthSteps = newAuthSteps.length > 1
                    ? Arrays.copyOfRange(newAuthSteps, 1, newAuthSteps.length)
                    : new AuthenticationStep[0];
        } else {
            newAuthSteps[0] = first;
            finalAuthSteps = newAuthSteps;
        }
        outboundAuthenticationConfig.setAuthenticationSteps(finalAuthSteps);
        rootApplication.setLocalAndOutBoundAuthenticationConfig(outboundAuthenticationConfig);
    }

    private boolean isOrganizationIdentifierHandlerConfigured(ServiceProvider rootApplication) {

        AuthenticationStep[] authSteps = rootApplication.getLocalAndOutBoundAuthenticationConfig()
                .getAuthenticationSteps();
        if (ArrayUtils.isNotEmpty(authSteps)) {
            AuthenticationStep exist = authSteps[0];
            return exist != null && exist.getLocalAuthenticatorConfigs() != null &&
                    stream(exist.getLocalAuthenticatorConfigs())
                            .anyMatch(auth -> ORGANIZATION_IDENTIFIER_HANDLER.equals(auth.getName()));
        }
        return false;
    }

    private IdpManager getIdentityProviderManager() {

        return OrgApplicationMgtDataHolder.getInstance().getIdpManager();
    }

    private ApplicationManagementService getApplicationManagementService() {

        return OrgApplicationMgtDataHolder.getInstance().getApplicationManagementService();
    }

    private boolean isOrganizationLoginIDP(IdentityProvider idp) {

        FederatedAuthenticatorConfig[] federatedAuthenticatorConfigs = idp.getFederatedAuthenticatorConfigs();
        return ArrayUtils.isNotEmpty(federatedAuthenticatorConfigs) &&
                ORGANIZATION_LOGIN_AUTHENTICATOR.equals(federatedAuthenticatorConfigs[0].getName());
    }

    private Map<String, String> buildAuditData(String mainApplicationName, String sharedTenantDomain,
                                               String conflictingOrgAppName, String conflictingOrgAppId,
                                               String failureReason) {

        Map<String, String> auditData = new HashMap<>();
        auditData.put("parentAppName", mainApplicationName);
        auditData.put("sharedTenantDomain", sharedTenantDomain);
        auditData.put("conflictingAppName", conflictingOrgAppName);
        auditData.put("conflictingAppId", conflictingOrgAppId);
        auditData.put("failureReason", failureReason);
        return auditData;
    }
}
