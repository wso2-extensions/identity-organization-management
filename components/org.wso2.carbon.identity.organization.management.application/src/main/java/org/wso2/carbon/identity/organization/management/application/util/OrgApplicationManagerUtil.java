/*
 * Copyright (c) 2022-2025, WSO2 LLC. (http://www.wso2.com).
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

package org.wso2.carbon.identity.organization.management.application.util;

import org.apache.commons.lang.ArrayUtils;
import org.apache.commons.lang.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.context.PrivilegedCarbonContext;
import org.wso2.carbon.database.utils.jdbc.NamedJdbcTemplate;
import org.wso2.carbon.identity.application.authentication.framework.util.FrameworkConstants;
import org.wso2.carbon.identity.application.common.IdentityApplicationManagementClientException;
import org.wso2.carbon.identity.application.common.IdentityApplicationManagementException;
import org.wso2.carbon.identity.application.common.model.ClaimConfig;
import org.wso2.carbon.identity.application.common.model.FederatedAuthenticatorConfig;
import org.wso2.carbon.identity.application.common.model.IdentityProvider;
import org.wso2.carbon.identity.application.common.model.IdentityProviderProperty;
import org.wso2.carbon.identity.application.common.model.LocalAndOutboundAuthenticationConfig;
import org.wso2.carbon.identity.application.common.model.RoleV2;
import org.wso2.carbon.identity.application.common.model.ServiceProvider;
import org.wso2.carbon.identity.application.common.model.ServiceProviderProperty;
import org.wso2.carbon.identity.application.common.model.script.AuthenticationScriptConfig;
import org.wso2.carbon.identity.application.common.util.IdentityApplicationConstants;
import org.wso2.carbon.identity.core.util.IdentityDatabaseUtil;
import org.wso2.carbon.identity.core.util.IdentityUtil;
import org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants;
import org.wso2.carbon.identity.organization.management.application.internal.OrgApplicationMgtDataHolder;
import org.wso2.carbon.identity.organization.management.application.model.operation.ApplicationShareRolePolicy;
import org.wso2.carbon.identity.organization.management.capability.governance.GovernancePolicyEvaluator;
import org.wso2.carbon.identity.organization.management.capability.governance.constant.GovernancePolicyConstants;
import org.wso2.carbon.identity.organization.management.capability.governance.exception.GovernancePolicyMgtException;
import org.wso2.carbon.identity.organization.management.capability.governance.model.GovernancePolicyEvaluationResult;
import org.wso2.carbon.identity.organization.management.service.OrganizationManager;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementClientException;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementException;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementServerException;
import org.wso2.carbon.identity.organization.management.service.util.OrganizationManagementUtil;
import org.wso2.carbon.identity.organization.management.service.util.Utils;
import org.wso2.carbon.identity.role.v2.mgt.core.RoleConstants;
import org.wso2.carbon.identity.role.v2.mgt.core.exception.IdentityRoleManagementException;
import org.wso2.carbon.identity.role.v2.mgt.core.model.RoleBasicInfo;
import org.wso2.carbon.utils.multitenancy.MultitenantConstants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.ErrorMessages.ERROR_CODE_ADAPTIVE_AUTH_NOT_ALLOWED_BY_GOVERNANCE;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.ORGANIZATION_LOGIN_AUTHENTICATOR;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.ORGANIZATION_SSO_IDP_IMAGE_URL;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.ROLE_SHARING_MODE;
import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.SHARE_WITH_ALL_CHILDREN;
import static org.wso2.carbon.identity.organization.management.ext.Constants.DELETING_SHARED_ROLE_IDS;
import static org.wso2.carbon.identity.organization.management.service.constant.OrganizationManagementConstants.IS_APP_SHARED;
import static org.wso2.carbon.idp.mgt.util.IdPManagementConstants.IS_SYSTEM_RESERVED_IDP_DISPLAY_NAME;
import static org.wso2.carbon.idp.mgt.util.IdPManagementConstants.IS_SYSTEM_RESERVED_IDP_FLAG;

/**
 * This class provides utility functions for the Organization Application Management.
 */
public class OrgApplicationManagerUtil {

    private static final Log LOG = LogFactory.getLog(OrgApplicationManagerUtil.class);

    private static final ThreadLocal<List<String>> b2bApplicationIds = new ThreadLocal<>();

    /**
     * Get a new Jdbc Template.
     *
     * @return a new Jdbc Template.
     */
    public static NamedJdbcTemplate getNewTemplate() {

        return new NamedJdbcTemplate(IdentityDatabaseUtil.getDataSource());
    }

    /**
     * Set property value to service provider indicating if it should be shared with all child organizations.
     *
     * @param serviceProvider The main application.
     * @param value           Property value.
     */
    public static void setShareWithAllChildrenProperty(ServiceProvider serviceProvider, boolean value) {

        Optional<ServiceProviderProperty> shareWithAllChildren = Arrays.stream(serviceProvider.getSpProperties())
                .filter(p -> SHARE_WITH_ALL_CHILDREN.equals(p.getName()))
                .findFirst();
        if (shareWithAllChildren.isPresent()) {
            shareWithAllChildren.get().setValue(Boolean.toString(value));
        } else {
            ServiceProviderProperty[] spProperties = serviceProvider.getSpProperties();
            ServiceProviderProperty[] newSpProperties = new ServiceProviderProperty[spProperties.length + 1];
            System.arraycopy(spProperties, 0, newSpProperties, 0, spProperties.length);

            ServiceProviderProperty shareWithAllChildrenProperty = new ServiceProviderProperty();
            shareWithAllChildrenProperty.setName(SHARE_WITH_ALL_CHILDREN);
            shareWithAllChildrenProperty.setValue(Boolean.TRUE.toString());
            newSpProperties[spProperties.length] = shareWithAllChildrenProperty;

            serviceProvider.setSpProperties(newSpProperties);
        }
    }

    /**
     * Remove the SHARE_WITH_ALL_CHILDREN property from service provider if it exists.
     *
     * @param serviceProvider The main application.
     */
    public static void removeShareWithAllChildrenProperty(ServiceProvider serviceProvider) {

        ServiceProviderProperty[] spProperties = serviceProvider.getSpProperties();
        if (spProperties == null) {
            return;
        }
        Optional<ServiceProviderProperty> shareWithAllChildren = Arrays.stream(spProperties)
                .filter(p -> SHARE_WITH_ALL_CHILDREN.equals(p.getName()))
                .findFirst();
        if (shareWithAllChildren.isPresent()) {
            ServiceProviderProperty[] newSpProperties = Arrays.stream(spProperties)
                    .filter(p -> !SHARE_WITH_ALL_CHILDREN.equals(p.getName()))
                    .toArray(ServiceProviderProperty[]::new);
            serviceProvider.setSpProperties(newSpProperties);
        }
    }

    /**
     * Checks whether the application is configured to be shared with all child organizations.
     *
     * @param properties The array of service provider properties.
     * @return true if SHARE_WITH_ALL_CHILDREN property is set to true, false otherwise.
     */
    public static boolean isShareWithAllChildren(ServiceProviderProperty[] properties) {

        if (properties == null) {
            return false;
        }
        return Arrays.stream(properties).anyMatch(property -> SHARE_WITH_ALL_CHILDREN
                .equalsIgnoreCase(property.getName()) && Boolean.parseBoolean(property.getValue()));
    }

    /**
     * Checks whether the `shareWithAllChildren` property is available in the service provider properties.
     *
     * @param properties The array of service provider properties.
     * @return true if SHARE_WITH_ALL_CHILDREN property is available, false otherwise.
     */
    public static boolean isShareWithAllChildrenPropertyAvailable(ServiceProviderProperty[] properties) {

        if (properties == null) {
            return false;
        }
        return Arrays.stream(properties).anyMatch(property -> SHARE_WITH_ALL_CHILDREN
                .equalsIgnoreCase(property.getName()));
    }

    /**
     * Set property value to service provider indicating the role sharing mode of the application. We only set the
     * property if the role sharing mode is ALL.
     * @param serviceProvider The application that the property should be set.
     * @param mode The role sharing mode of the application.
     */
    public static void setAppAssociatedRoleSharingMode(ServiceProvider serviceProvider,
                                                       ApplicationShareRolePolicy.Mode mode) {

        Optional<ServiceProviderProperty> roleSharingMode = Arrays.stream(serviceProvider.getSpProperties())
                .filter(p -> ROLE_SHARING_MODE.equals(p.getName()))
                .findFirst();
        if (roleSharingMode.isPresent()) {
            roleSharingMode.get().setValue(mode.toString());
        } else {
            ServiceProviderProperty[] spProperties = serviceProvider.getSpProperties();
            ServiceProviderProperty[] newSpProperties = new ServiceProviderProperty[spProperties.length + 1];
            System.arraycopy(spProperties, 0, newSpProperties, 0, spProperties.length);

            ServiceProviderProperty roleSharingModeProperty = new ServiceProviderProperty();
            roleSharingModeProperty.setName(ROLE_SHARING_MODE);
            roleSharingModeProperty.setValue(mode.toString());
            newSpProperties[spProperties.length] = roleSharingModeProperty;

            serviceProvider.setSpProperties(newSpProperties);
        }
    }

    /**
     * Get the role sharing mode of the application associated with the service provider.
     * If the property is not set, it will return ALL as the default mode. For all the applications that shared with
     * new Role Sharing feature, the role sharing mode will be added to sp properties. If it's not available, it means
     * the application is shared with the old way, which is sharing all the roles with all child organizations.
     *
     * @param serviceProvider The service provider of the application.
     * @return The role sharing mode of the application.
     */
    public static ApplicationShareRolePolicy.Mode getAppAssociatedRoleSharingMode(ServiceProvider serviceProvider) {

        Optional<ServiceProviderProperty> roleSharingMode = Arrays.stream(serviceProvider.getSpProperties())
                .filter(p -> ROLE_SHARING_MODE.equals(p.getName()))
                .findFirst();
        return roleSharingMode.map(serviceProviderProperty -> ApplicationShareRolePolicy.Mode.valueOf(
                serviceProviderProperty.getValue())).orElse(ApplicationShareRolePolicy.Mode.ALL);
    }

    /**
     * Set property value to service provider indicating if the app is shared with any child organizations.
     *
     * @param serviceProvider The main application.
     * @param value           The property value.
     */
    public static void setIsAppSharedProperty(ServiceProvider serviceProvider, boolean value) {

        Optional<ServiceProviderProperty> appShared = Arrays.stream(serviceProvider.getSpProperties())
                .filter(p -> IS_APP_SHARED.equals(p.getName()))
                .findFirst();
        if (appShared.isPresent()) {
            appShared.get().setValue(Boolean.toString(value));
            return;
        }
        ServiceProviderProperty[] spProperties = serviceProvider.getSpProperties();
        ServiceProviderProperty[] newSpProperties = new ServiceProviderProperty[spProperties.length + 1];
        System.arraycopy(spProperties, 0, newSpProperties, 0, spProperties.length);

        ServiceProviderProperty isAppSharedProperty = new ServiceProviderProperty();
        isAppSharedProperty.setName(IS_APP_SHARED);
        isAppSharedProperty.setValue(Boolean.toString(value));
        newSpProperties[spProperties.length] = isAppSharedProperty;

        serviceProvider.setSpProperties(newSpProperties);
    }

    /**
     * Check whether the application is a system application.
     *
     * @param applicationName The name of the application
     * @return True if the provided application is a system application.
     */
    public static boolean isSystemApplication(String applicationName) {

        Set<String> systemApplications = OrgApplicationMgtDataHolder.getInstance().getApplicationManagementService()
                .getSystemApplications();
        return systemApplications != null && systemApplications.stream().anyMatch(applicationName::equalsIgnoreCase);
    }

    /**
     * Retrieve the B2B application IDs.
     *
     * @return B2B application IDs.
     */
    public static List<String> getB2BApplicationIds() {

        return b2bApplicationIds.get();
    }

    /**
     * Sets the thread local value to persist the B2B application IDs.
     *
     * @param b2BApplicationIds The email verification state to be skipped.
     */
    public static void setB2BApplicationIds(List<String> b2BApplicationIds) {

        OrgApplicationManagerUtil.b2bApplicationIds.set(b2BApplicationIds);
    }

    /**
     * Clear the thread local used to persist the B2B application IDs.
     */
    public static void clearB2BApplicationIds() {

        b2bApplicationIds.remove();
    }

    /**
     * Create a new identity provider for the organization SSO.
     *
     * @return The created identity provider.
     */
    public static IdentityProvider createOrganizationSSOIDP() {

        FederatedAuthenticatorConfig authConfig = new FederatedAuthenticatorConfig();
        authConfig.setName(ORGANIZATION_LOGIN_AUTHENTICATOR);
        authConfig.setDisplayName(ORGANIZATION_LOGIN_AUTHENTICATOR);
        authConfig.setEnabled(true);

        IdentityProvider idp = new IdentityProvider();
        idp.setIdentityProviderName(FrameworkConstants.ORGANIZATION_LOGIN_IDP_NAME);
        idp.setImageUrl(ORGANIZATION_SSO_IDP_IMAGE_URL);
        idp.setPrimary(false);
        idp.setFederationHub(false);
        idp.setIdentityProviderDescription("Identity provider for Organization SSO.");
        idp.setHomeRealmId(FrameworkConstants.ORGANIZATION_LOGIN_HOME_REALM_IDENTIFIER);
        idp.setDefaultAuthenticatorConfig(authConfig);
        idp.setFederatedAuthenticatorConfigs(new FederatedAuthenticatorConfig[]{authConfig});
        ClaimConfig claimConfig = new ClaimConfig();
        claimConfig.setLocalClaimDialect(true);
        idp.setClaimConfig(claimConfig);

        // Add system reserved properties.
        IdentityProviderProperty[] idpProperties = new IdentityProviderProperty[1];
        IdentityProviderProperty property = new IdentityProviderProperty();
        property.setName(IS_SYSTEM_RESERVED_IDP_FLAG);
        property.setDisplayName(IS_SYSTEM_RESERVED_IDP_DISPLAY_NAME);
        property.setValue("true");
        idpProperties[0] = property;
        idp.setIdpProperties(idpProperties);

        return idp;
    }

    /**
     * Get the default authentication configuration of service provider.
     *
     * @return The default authentication configuration.
     * @throws OrganizationManagementServerException Exception thrown when retrieving default service provider.
     */
    public static LocalAndOutboundAuthenticationConfig getDefaultAuthenticationConfig() throws
            OrganizationManagementServerException {

        ServiceProvider defaultSP = getDefaultServiceProvider();
        return defaultSP != null ? defaultSP.getLocalAndOutBoundAuthenticationConfig() : null;
    }

    private static ServiceProvider getDefaultServiceProvider() throws OrganizationManagementServerException {

        try {
            return OrgApplicationMgtDataHolder.getInstance().getApplicationManagementService()
                    .getServiceProvider(IdentityApplicationConstants.DEFAULT_SP_CONFIG,
                            MultitenantConstants.SUPER_TENANT_DOMAIN_NAME);
        } catch (IdentityApplicationManagementException e) {
            throw new OrganizationManagementServerException("Error while retrieving default service provider", null, e);
        }
    }

    public static OrganizationManagementClientException handleClientException(OrgApplicationMgtConstants.ErrorMessages
                                                                                      error) {
        return new OrganizationManagementClientException(error.getMessage(), error.getDescription(), error.getCode());
    }

    /**
     * Throw an OrganizationManagementServerException upon server side error in organization management.
     *
     * @param error The error enum.
     * @param e     The error.
     * @return OrganizationManagementServerException
     */
    public static OrganizationManagementServerException handleServerException(OrgApplicationMgtConstants.ErrorMessages
                                                                                      error, Throwable e) {

        String description = error.getDescription();
        return new OrganizationManagementServerException(error.getMessage(), description, error.getCode(), e);
    }

    /**
     * Throw an OrganizationManagementServerException upon server side error in organization management.
     *
     * @param error The error enum.
     * @param e     The error.
     * @param data  The error message data.
     * @return OrganizationManagementServerException
     */
    public static OrganizationManagementServerException handleServerException(
            OrgApplicationMgtConstants.ErrorMessages error, Throwable e, String... data) {

        String description = error.getDescription();
        if (ArrayUtils.isNotEmpty(data)) {
            description = String.format(description, data);
        }
        return new OrganizationManagementServerException(error.getMessage(), description, error.getCode(), e);
    }

    /**
     * Checks whether the adaptive script in the incoming service provider is unchanged compared to the existing one.
     *
     * @param existingServiceProvider The currently persisted service provider; may be {@code null} for creates.
     * @param newScript               The incoming adaptive script configuration.
     * @return {@code true} if the script content and enabled state are identical to the existing script.
     */
    public static boolean isAdaptiveScriptUnchanged(ServiceProvider existingServiceProvider,
            AuthenticationScriptConfig newScript) {

        if (existingServiceProvider == null) {
            return false;
        }
        LocalAndOutboundAuthenticationConfig existingConfig =
                existingServiceProvider.getLocalAndOutBoundAuthenticationConfig();
        if (existingConfig == null || existingConfig.getAuthenticationScriptConfig() == null) {
            return false;
        }
        AuthenticationScriptConfig existingScript = existingConfig.getAuthenticationScriptConfig();
        return existingScript.isEnabled() == newScript.isEnabled() &&
                StringUtils.equals(StringUtils.stripEnd(existingScript.getContent(), null),
                        StringUtils.stripEnd(newScript.getContent(), null));
    }

    /**
     * Checks whether the adaptive authentication is blocked by governance policies for the given tenant domain.
     *
     * @param tenantDomain The tenant domain of the organization.
     * @return {@code true} if adaptive auth is blocked, {@code false} otherwise.
     * @throws IdentityApplicationManagementException If an error occurs during policy evaluation.
     */
    public static boolean isAdaptiveAuthBlockedByGovernance(String tenantDomain)
            throws IdentityApplicationManagementException {

        if (!Utils.isAdaptiveAuthEnabledForOrgGovernance()) {
            return true;
        }
        GovernancePolicyEvaluator evaluator = OrgApplicationMgtDataHolder.getInstance().getGovernancePolicyEvaluator();
        if (evaluator == null) {
            return true;
        }
        try {
            OrganizationManager organizationManager =
                    OrgApplicationMgtDataHolder.getInstance().getOrganizationManager();
            String orgId = organizationManager.resolveOrganizationId(tenantDomain);
            GovernancePolicyEvaluationResult result = evaluator.evaluate(orgId,
                    GovernancePolicyConstants.ResourceType.Application.ADAPTIVE_AUTH,
                    GovernancePolicyConstants.ResourceType.APPLICATION);
            if (!result.isAllowed()) {
                return true;
            }
            String userResidentOrgId = PrivilegedCarbonContext.getThreadLocalCarbonContext()
                    .getUserResidentOrganizationId();
            if (StringUtils.isNotBlank(userResidentOrgId)) {
                String userResidentTenantDomain = organizationManager.resolveTenantDomain(userResidentOrgId);
                // Allow the adaptive script only for root org shared users.
                if (!OrganizationManagementUtil.isOrganization(userResidentTenantDomain)) {
                    return false;
                }
                throw new IdentityApplicationManagementClientException(
                        ERROR_CODE_ADAPTIVE_AUTH_NOT_ALLOWED_BY_GOVERNANCE.getCode(),
                        ERROR_CODE_ADAPTIVE_AUTH_NOT_ALLOWED_BY_GOVERNANCE.getMessage(),
                        ERROR_CODE_ADAPTIVE_AUTH_NOT_ALLOWED_BY_GOVERNANCE.getDescription());
            }
        } catch (OrganizationManagementException | GovernancePolicyMgtException e) {
            throw new IdentityApplicationManagementException(
                    "Error evaluating governance policy for adaptive auth capability.", e);
        }
        return true;
    }

    /**
     * Get the application audience roles of the given shared application in its organization. This includes the roles
     * inherited from the main application and the roles created by the organization.
     *
     * @param sharedAppId  ID of the shared application.
     * @param tenantDomain Tenant domain of the shared application.
     * @return Roles of the shared application.
     * @throws IdentityRoleManagementException If an error occurs while retrieving the roles.
     */
    public static List<RoleV2> getRolesOfSharedApplication(String sharedAppId, String tenantDomain)
            throws IdentityRoleManagementException {

        List<RoleV2> roles = new ArrayList<>();
        for (RoleBasicInfo role : OrgApplicationMgtDataHolder.getInstance().getRoleManagementServiceV2()
                .getRolesAssociatedWithApplication(sharedAppId, tenantDomain)) {
            roles.add(new RoleV2(role.getId(), role.getName()));
        }
        return roles;
    }

    /**
     * Get all the organization audience roles of the given organization. This includes the roles shared from the
     * parent organization and the roles created by the organization.
     *
     * @param tenantDomain Tenant domain of the organization.
     * @return Organization audience roles of the organization.
     * @throws IdentityRoleManagementException If an error occurs while retrieving the roles.
     */
    public static List<RoleV2> getOrganizationRoles(String tenantDomain) throws IdentityRoleManagementException {

        String filter = RoleConstants.AUDIENCE + " " + RoleConstants.EQ + " " + RoleConstants.ORGANIZATION;
        int maximumPage = IdentityUtil.getMaximumItemPerPage();
        int offset = 1;
        List<RoleV2> organizationRoles = new ArrayList<>();
        List<RoleBasicInfo> chunkOfRoles;
        do {
            chunkOfRoles = OrgApplicationMgtDataHolder.getInstance().getRoleManagementServiceV2()
                    .getRoles(filter, maximumPage, offset, null, null, tenantDomain);
            for (RoleBasicInfo role : chunkOfRoles) {
                organizationRoles.add(new RoleV2(role.getId(), role.getName()));
            }
            offset += chunkOfRoles.size();
        } while (!chunkOfRoles.isEmpty() && chunkOfRoles.size() == maximumPage);
        return organizationRoles;
    }

    /**
     * Mark the shared app's shared roles (not the org's own roles) in DELETING_SHARED_ROLE_IDS before it is deleted.
     * The caller restores the DELETING_SHARED_ROLE_IDS value it read before marking once the app is deleted.
     */
    public static void markSharedApplicationRolesForDeletion(String sharedAppId, String sharedTenantDomain) {

        try {
            List<String> appRoleIds = OrgApplicationMgtDataHolder.getInstance().getRoleManagementServiceV2()
                    .getRolesAssociatedWithApplication(sharedAppId, sharedTenantDomain).stream()
                    .map(RoleBasicInfo::getId)
                    .collect(Collectors.toList());
            if (appRoleIds.isEmpty()) {
                return;
            }
            markSharedRolesForDeletion(OrgApplicationMgtDataHolder.getInstance().getRoleManagementServiceV2()
                    .getSharedRoleToMainRoleMappingsBySubOrg(appRoleIds, sharedTenantDomain).keySet());
        } catch (IdentityRoleManagementException e) {
            // Unsharing must not fail for this; the role deletions are then reported as usual.
            LOG.warn("Error while resolving the shared roles of the shared application: " + sharedAppId, e);
        }
    }

    /**
     * Add shared role IDs to DELETING_SHARED_ROLE_IDS, so role listeners can skip their deletion. The stored set is
     * replaced, not changed, so a caller can restore the value it read before marking.
     */
    public static void markSharedRolesForDeletion(Collection<String> sharedRoleIds) {

        if (sharedRoleIds == null || sharedRoleIds.isEmpty()) {
            return;
        }
        Set<String> markedRoleIds = new HashSet<>(sharedRoleIds);
        Object marked = IdentityUtil.threadLocalProperties.get().get(DELETING_SHARED_ROLE_IDS);
        // Null when nothing is marked yet; the type check also keeps the cast of the untyped value safe.
        if (marked instanceof Collection) {
            for (Object markedRoleId : (Collection<?>) marked) {
                markedRoleIds.add(String.valueOf(markedRoleId));
            }
        }
        IdentityUtil.threadLocalProperties.get().put(DELETING_SHARED_ROLE_IDS, markedRoleIds);
    }

    /**
     * Restore a thread-local property to the value read before it was set, as shared role handling can be nested.
     */
    public static void restoreThreadLocalProperty(String key, Object previousValue) {

        if (previousValue == null) {
            IdentityUtil.threadLocalProperties.get().remove(key);
        } else {
            IdentityUtil.threadLocalProperties.get().put(key, previousValue);
        }
    }
}
