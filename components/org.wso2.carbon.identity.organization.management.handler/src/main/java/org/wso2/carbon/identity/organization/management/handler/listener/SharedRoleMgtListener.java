/*
 * Copyright (c) 2023-2025, WSO2 LLC. (https://www.wso2.com).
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

package org.wso2.carbon.identity.organization.management.handler.listener;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.collections.MapUtils;
import org.apache.commons.lang.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.context.PrivilegedCarbonContext;
import org.wso2.carbon.identity.application.common.IdentityApplicationManagementException;
import org.wso2.carbon.identity.application.common.model.AssociatedRolesConfig;
import org.wso2.carbon.identity.application.common.model.RoleV2;
import org.wso2.carbon.identity.application.common.model.ServiceProvider;
import org.wso2.carbon.identity.application.mgt.ApplicationManagementService;
import org.wso2.carbon.identity.application.mgt.ApplicationMgtUtil;
import org.wso2.carbon.identity.application.mgt.listener.AbstractApplicationMgtListener;
import org.wso2.carbon.identity.central.log.mgt.utils.LogConstants;
import org.wso2.carbon.identity.central.log.mgt.utils.LoggerUtils;
import org.wso2.carbon.identity.core.util.IdentityTenantUtil;
import org.wso2.carbon.identity.core.util.IdentityUtil;
import org.wso2.carbon.identity.organization.management.application.OrgApplicationManager;
import org.wso2.carbon.identity.organization.management.application.model.SharedApplication;
import org.wso2.carbon.identity.organization.management.application.util.OrgApplicationManagerUtil;
import org.wso2.carbon.identity.organization.management.handler.internal.OrganizationManagementHandlerDataHolder;
import org.wso2.carbon.identity.organization.management.handler.util.SharedRoleMgtUtil;
import org.wso2.carbon.identity.organization.management.service.OrganizationManager;
import org.wso2.carbon.identity.organization.management.service.exception.OrganizationManagementException;
import org.wso2.carbon.identity.organization.management.service.util.OrganizationManagementUtil;
import org.wso2.carbon.identity.role.v2.mgt.core.RoleConstants;
import org.wso2.carbon.identity.role.v2.mgt.core.RoleManagementService;
import org.wso2.carbon.identity.role.v2.mgt.core.exception.IdentityRoleManagementException;
import org.wso2.carbon.identity.role.v2.mgt.core.model.RoleBasicInfo;
import org.wso2.carbon.utils.AuditLog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import static org.wso2.carbon.identity.organization.management.application.constant.OrgApplicationMgtConstants.IS_FRAGMENT_APP;
import static org.wso2.carbon.identity.organization.management.ext.Constants.DELETING_SHARED_ROLE_IDS;
import static org.wso2.carbon.identity.organization.management.ext.Constants.IS_SHARED_ROLE_CREATION;
import static org.wso2.carbon.identity.organization.management.service.constant.OrganizationManagementConstants.SUPER_ORG_ID;

/**
 * Application management listener to handle shared roles in organizations.
 */
public class SharedRoleMgtListener extends AbstractApplicationMgtListener {

    private static final Log LOG = LogFactory.getLog(SharedRoleMgtListener.class);
    private static final String REMOVED_APPLICATION_AUDIENCE_ROLES = "removedApplicationAudienceRoles";
    private static final String ADDED_APPLICATION_AUDIENCE_ROLES = "addedApplicationAudienceRoles";
    private static final String REMOVED_ORGANIZATION_AUDIENCE_ROLES = "removedOrganizationAudienceRoles";
    private static final String ADDED_ORGANIZATION_AUDIENCE_ROLES = "addedOrganizationAudienceRoles";
    private static final String ORGANIZATION_CUSTOM_ROLES_DISABLED = "organizationCustomRolesDisabled";
    private static final String SPACE = " ";
    private final ExecutorService executorService = Executors.newFixedThreadPool(5);
    ApplicationManagementService applicationManagementService =
            OrganizationManagementHandlerDataHolder.getInstance().getApplicationManagementService();
    OrganizationManager organizationManager =
            OrganizationManagementHandlerDataHolder.getInstance().getOrganizationManager();
    OrgApplicationManager orgApplicationManager =
            OrganizationManagementHandlerDataHolder.getInstance().getOrgApplicationManager();
    RoleManagementService roleManagementService =
            OrganizationManagementHandlerDataHolder.getInstance().getRoleManagementServiceV2();

    @Override
    public int getDefaultOrderId() {

        return 49;
    }

    @Override
    public boolean doPreUpdateApplication(ServiceProvider serviceProvider, String tenantDomain, String userName)
            throws IdentityApplicationManagementException {

        // Associated role changes on main applications in tenant need to be handled here.
        try {
            if (isFragmentApp(serviceProvider)) {
                return true;
            }
            markIfOrganizationCustomRolesDisabled(serviceProvider, tenantDomain);
            String applicationResourceId = serviceProvider.getApplicationResourceId();
            // Get the currently associated roles set from DB/cache.
            String existingAllowedAudienceForRoleAssociation =
                    applicationManagementService.getAllowedAudienceForRoleAssociation(applicationResourceId,
                            tenantDomain);
            List<RoleV2> existingAssociatedRolesList =
                    applicationManagementService.getAssociatedRolesOfApplication(applicationResourceId, tenantDomain);

            String updatedAllowedAudienceForRoleAssociation = ((serviceProvider.getAssociatedRolesConfig() == null) ||
                    (serviceProvider.getAssociatedRolesConfig().getAllowedAudience() == null)) ?
                    RoleConstants.APPLICATION : serviceProvider.getAssociatedRolesConfig().getAllowedAudience();

            // If the existing and updated audiences are both organization, no need to update the roles.
            if (RoleConstants.ORGANIZATION.equalsIgnoreCase(existingAllowedAudienceForRoleAssociation) &&
                    RoleConstants.ORGANIZATION.equalsIgnoreCase(updatedAllowedAudienceForRoleAssociation)) {
                return true;
            }

            List<RoleV2> updatedAssociatedRolesList = new ArrayList<>();
            if (serviceProvider.getAssociatedRolesConfig() != null &&
                    serviceProvider.getAssociatedRolesConfig().getRoles() != null) {

                switch (updatedAllowedAudienceForRoleAssociation.toLowerCase()) {
                    case RoleConstants.APPLICATION:
                        updatedAssociatedRolesList =
                                Arrays.asList(serviceProvider.getAssociatedRolesConfig().getRoles());
                        break;
                    case RoleConstants.ORGANIZATION:
                        RoleManagementService roleManagementService = OrganizationManagementHandlerDataHolder
                                .getInstance().getRoleManagementServiceV2();
                        List<RoleBasicInfo> chunkOfRoles;
                        int offset = 1;
                        int maximumPage = IdentityUtil.getMaximumItemPerPage();
                        List<RoleBasicInfo> allRoles = new ArrayList<>();
                        if (roleManagementService != null) {
                            do {
                                chunkOfRoles = roleManagementService.
                                        getRoles(RoleConstants.AUDIENCE + SPACE + RoleConstants.EQ + SPACE +
                                                        RoleConstants.ORGANIZATION, maximumPage, offset, null, null,
                                                tenantDomain);
                                if (!chunkOfRoles.isEmpty()) {
                                    allRoles.addAll(chunkOfRoles);
                                    offset += chunkOfRoles.size(); // Move to the next chunk
                                }
                            } while (chunkOfRoles.size() == maximumPage);

                            for (RoleBasicInfo roleBasicInfo : allRoles) {
                                updatedAssociatedRolesList.add(new RoleV2(roleBasicInfo.getId(),
                                        roleBasicInfo.getName()));
                            }
                        }
                        break;
                }
            }

            if (CollectionUtils.isEmpty(existingAssociatedRolesList) &&
                    CollectionUtils.isEmpty(updatedAssociatedRolesList)) {
                // No change in roles list.
                return true;
            }

            // Creating a copy of the list to avoid concurrent modification to facilitate lambda operations.
            List<RoleV2> finalUpdatedAssociatedRolesList = updatedAssociatedRolesList;
            /*
            if old and new audiences are equals, need to handle the role diff.
             */
            if (existingAllowedAudienceForRoleAssociation.equalsIgnoreCase(updatedAllowedAudienceForRoleAssociation)) {
                switch (updatedAllowedAudienceForRoleAssociation.toLowerCase()) {
                    case RoleConstants.APPLICATION:
                        List<RoleV2> addedApplicationAudienceRoles = finalUpdatedAssociatedRolesList.stream()
                                .filter(updatedRole -> !existingAssociatedRolesList.contains(updatedRole))
                                .collect(Collectors.toList());

                        List<RoleV2> removedApplicationAudienceRoles = existingAssociatedRolesList.stream()
                                .filter(existingRole -> !finalUpdatedAssociatedRolesList.contains(existingRole))
                                .collect(Collectors.toList());
                        // Add to threadLocal.
                        IdentityUtil.threadLocalProperties.get()
                                .put(ADDED_APPLICATION_AUDIENCE_ROLES, addedApplicationAudienceRoles);
                        IdentityUtil.threadLocalProperties.get()
                                .put(REMOVED_APPLICATION_AUDIENCE_ROLES, removedApplicationAudienceRoles);
                        return true;
                    case RoleConstants.ORGANIZATION:
                        if (existingAssociatedRolesList.equals(finalUpdatedAssociatedRolesList)) {
                            // Nothing to change in shared applications' organizations.
                            return true;
                        }
                        // Get the added roles and removed roles.
                        List<RoleV2> addedOrganizationAudienceRoles = finalUpdatedAssociatedRolesList.stream()
                                .filter(updatedRole -> !existingAssociatedRolesList.contains(updatedRole))
                                .collect(Collectors.toList());

                        List<RoleV2> removedOrganizationAudienceRoles = existingAssociatedRolesList.stream()
                                .filter(existingRole -> !finalUpdatedAssociatedRolesList.contains(existingRole))
                                .collect(Collectors.toList());
                        // Add to threadLocal.
                        IdentityUtil.threadLocalProperties.get()
                                .put(ADDED_ORGANIZATION_AUDIENCE_ROLES, addedOrganizationAudienceRoles);
                        IdentityUtil.threadLocalProperties.get()
                                .put(REMOVED_ORGANIZATION_AUDIENCE_ROLES, removedOrganizationAudienceRoles);
                        return true;
                }
            }

            /*
            If audience has changed from application to organization, all previous associated roles will be deleted.
            For updated organization roles, create shared role in organizations below if applicable.
             */
            if (RoleConstants.APPLICATION.equalsIgnoreCase(existingAllowedAudienceForRoleAssociation) &&
                    RoleConstants.ORGANIZATION.equalsIgnoreCase(updatedAllowedAudienceForRoleAssociation)) {

                // Add to thread local.
                IdentityUtil.threadLocalProperties.get()
                        .put(REMOVED_APPLICATION_AUDIENCE_ROLES, existingAssociatedRolesList);
                IdentityUtil.threadLocalProperties.get()
                        .put(ADDED_ORGANIZATION_AUDIENCE_ROLES, finalUpdatedAssociatedRolesList);
                return true;
            }

            /*
             If audience has changed from organization to application, need to remove the organization roles.
             Nothing to handle in application audience roles because they will be added/deleted in shared orgs
             based on role creation/deletion.
             */
            if (RoleConstants.ORGANIZATION.equalsIgnoreCase(existingAllowedAudienceForRoleAssociation) &&
                    RoleConstants.APPLICATION.equalsIgnoreCase(updatedAllowedAudienceForRoleAssociation)) {

                // Add to thread local.
                IdentityUtil.threadLocalProperties.get()
                        .put(REMOVED_ORGANIZATION_AUDIENCE_ROLES, existingAssociatedRolesList);
                return true;
            }
        } catch (IdentityRoleManagementException e) {
            throw new IdentityApplicationManagementException(
                    String.format("Error while retrieving organization roles to be updated related " +
                            "to application %s update.", serviceProvider.getApplicationID()), e);

        }
        return true;
    }

    @Override
    public boolean doPostUpdateApplication(ServiceProvider serviceProvider, String tenantDomain, String userName)
            throws IdentityApplicationManagementException {

        try {
            if (isFragmentApp(serviceProvider)) {
                return true;
            }
            Object addedAppRoles = IdentityUtil.threadLocalProperties.get().get(ADDED_APPLICATION_AUDIENCE_ROLES);
            if (addedAppRoles != null) {
                List<RoleV2> addedAppRolesList = (List<RoleV2>) addedAppRoles;
                // The roles created here are shared copies, so role listeners can skip their creation.
                Object previousIsSharedRoleCreation =
                        IdentityUtil.threadLocalProperties.get().put(IS_SHARED_ROLE_CREATION, true);
                try {
                    handleAddedApplicationAudienceRolesOnAppUpdate(addedAppRolesList, serviceProvider, tenantDomain);
                } finally {
                    OrgApplicationManagerUtil.restoreThreadLocalProperty(IS_SHARED_ROLE_CREATION,
                            previousIsSharedRoleCreation);
                }
            }

            Object removedAppRoles = IdentityUtil.threadLocalProperties.get().get(REMOVED_APPLICATION_AUDIENCE_ROLES);
            if (removedAppRoles != null) {
                List<RoleV2> removedAppRolesList = (List<RoleV2>) removedAppRoles;
                handleRemovedApplicationAudienceRolesOnAppUpdate(removedAppRolesList, tenantDomain);
            }

            Object addedOrgRoles = IdentityUtil.threadLocalProperties.get().get(ADDED_ORGANIZATION_AUDIENCE_ROLES);
            if (addedOrgRoles != null) {
                List<RoleV2> addedOrgRolesList = (List<RoleV2>) addedOrgRoles;
                List<RoleV2> namesResolvedAddedRolesList = addedOrgRolesList.stream()
                        .map(role -> {
                            try {
                                String roleName = roleManagementService.getRoleNameByRoleId(role.getId(), tenantDomain);
                                if (roleName != null) {
                                    return new RoleV2(role.getId(), roleName);
                                }
                                return null;
                            } catch (Exception e) {
                                LOG.error("Failed to resolve role name of role id: " + role.getId());
                                return null;
                            }
                        })
                        .filter(Objects::nonNull) // Filter out null values (roles that couldn't be resolved)
                        .collect(Collectors.toList());

                handleAddedOrganizationAudienceRolesOnAppUpdate(namesResolvedAddedRolesList, serviceProvider,
                        tenantDomain);
            }

            Object removedOrgRoles = IdentityUtil.threadLocalProperties.get().get(REMOVED_ORGANIZATION_AUDIENCE_ROLES);
            if (removedOrgRoles != null) {
                List<RoleV2> removedOrgRolesList = (List<RoleV2>) removedOrgRoles;
                handleRemovedOrganizationAudienceRolesOnAppUpdate(removedOrgRolesList, serviceProvider, tenantDomain);
            }

            if (Boolean.TRUE.equals(
                    IdentityUtil.threadLocalProperties.get().get(ORGANIZATION_CUSTOM_ROLES_DISABLED))) {
                handleDisabledOrganizationCustomRolesOnAppUpdate(serviceProvider, tenantDomain);
            }
        } catch (OrganizationManagementException | IdentityRoleManagementException e) {
            throw new IdentityApplicationManagementException(
                    String.format("Error while updating shared roles related to application %s update.",
                            serviceProvider.getApplicationID()), e);
        } finally {
            IdentityUtil.threadLocalProperties.get().remove(ADDED_APPLICATION_AUDIENCE_ROLES);
            IdentityUtil.threadLocalProperties.get().remove(REMOVED_APPLICATION_AUDIENCE_ROLES);
            IdentityUtil.threadLocalProperties.get().remove(ADDED_ORGANIZATION_AUDIENCE_ROLES);
            IdentityUtil.threadLocalProperties.get().remove(REMOVED_ORGANIZATION_AUDIENCE_ROLES);
            IdentityUtil.threadLocalProperties.get().remove(ORGANIZATION_CUSTOM_ROLES_DISABLED);
        }
        return true;
    }

    /**
     * Mark the update if it turns off organization custom roles for the application.
     *
     * @param updatedApplication Updated main application.
     * @param tenantDomain       Tenant domain of the main application.
     * @throws IdentityApplicationManagementException If an error occurs while retrieving the stored application.
     */
    private void markIfOrganizationCustomRolesDisabled(ServiceProvider updatedApplication, String tenantDomain)
            throws IdentityApplicationManagementException {

        // Clear a marker left on the thread by an earlier update which failed before the post update listener.
        IdentityUtil.threadLocalProperties.get().remove(ORGANIZATION_CUSTOM_ROLES_DISABLED);
        if (StringUtils.isBlank(updatedApplication.getApplicationResourceId())) {
            return;
        }
        ServiceProvider storedApplication = applicationManagementService.getApplicationByResourceId(
                updatedApplication.getApplicationResourceId(), tenantDomain);
        if (!ApplicationMgtUtil.isOrganizationCustomRolesEnabled(storedApplication, RoleConstants.APPLICATION)) {
            return;
        }
        // The updated application uses application audience roles if the audience is not given.
        String updatedAllowedAudience = updatedApplication.getAssociatedRolesConfig() == null ||
                updatedApplication.getAssociatedRolesConfig().getAllowedAudience() == null ?
                RoleConstants.APPLICATION : updatedApplication.getAssociatedRolesConfig().getAllowedAudience();
        boolean isEnabledForUpdatedApplication = updatedApplication.isEnhancedOrganizationAuthenticationEnabled()
                && updatedApplication.isOrganizationCustomRolesEnabled()
                && RoleConstants.APPLICATION.equalsIgnoreCase(updatedAllowedAudience);
        if (!isEnabledForUpdatedApplication) {
            IdentityUtil.threadLocalProperties.get().put(ORGANIZATION_CUSTOM_ROLES_DISABLED, true);
        }
    }

    /**
     * Delete the application roles created by the organizations for the shared applications of the main application,
     * as organizations are no longer allowed to create custom application roles for them. The roles inherited from the
     * main application are not deleted. The deletion is done asynchronously per shared application.
     *
     * @param mainApplication Main application.
     * @param tenantDomain    Tenant domain of the main application.
     * @throws OrganizationManagementException If an error occurs while retrieving the shared applications.
     */
    private void handleDisabledOrganizationCustomRolesOnAppUpdate(ServiceProvider mainApplication,
                                                                  String tenantDomain)
            throws OrganizationManagementException {

        String mainAppId = mainApplication.getApplicationResourceId();
        String mainAppOrgId = organizationManager.resolveOrganizationId(tenantDomain);
        List<SharedApplication> sharedApplications =
                orgApplicationManager.getSharedApplications(mainAppOrgId, mainAppId);
        if (CollectionUtils.isEmpty(sharedApplications)) {
            return;
        }
        // Resolve the initiator in the request thread, as the carbon context is not available in the async tasks.
        String initiatorId = IdentityUtil.getInitiatorId(
                PrivilegedCarbonContext.getThreadLocalCarbonContext().getUsername(),
                PrivilegedCarbonContext.getThreadLocalCarbonContext().getTenantDomain());
        for (SharedApplication sharedApplication : sharedApplications) {
            CompletableFuture.runAsync(() -> {
                String sharedAppOrgId = sharedApplication.getOrganizationId();
                try {
                    String sharedAppTenantDomain = organizationManager.resolveTenantDomain(sharedAppOrgId);
                    PrivilegedCarbonContext.startTenantFlow();
                    PrivilegedCarbonContext.getThreadLocalCarbonContext().setTenantDomain(sharedAppTenantDomain, true);
                    deleteOrganizationCustomRoles(sharedApplication.getSharedApplicationId(),
                            sharedAppTenantDomain, sharedAppOrgId, initiatorId);
                } catch (IdentityRoleManagementException | OrganizationManagementException e) {
                    LOG.error(String.format("Exception occurred while deleting the application roles created by " +
                            "organization: %s", sharedAppOrgId), e);
                } finally {
                    PrivilegedCarbonContext.endTenantFlow();
                }
            }, executorService).exceptionally(throwable -> {
                LOG.error(String.format("Exception occurred while deleting the application roles created by " +
                        "organization: %s", sharedApplication.getOrganizationId()), throwable);
                return null;
            });
        }
    }

    /**
     * Delete the application roles created by the organization for the shared application, and audit each deletion.
     *
     * @param sharedAppId           Shared application ID.
     * @param sharedAppTenantDomain Tenant domain of the shared application.
     * @param sharedAppOrgId        Organization ID of the shared application.
     * @param initiatorId           ID of the initiator of the deletion.
     * @throws IdentityRoleManagementException If an error occurs while retrieving the roles.
     */
    private void deleteOrganizationCustomRoles(String sharedAppId, String sharedAppTenantDomain,
                                               String sharedAppOrgId, String initiatorId)
            throws IdentityRoleManagementException {

        for (RoleBasicInfo role : getOrganizationCustomRoles(sharedAppId, sharedAppTenantDomain)) {
            try {
                roleManagementService.deleteRole(role.getId(), sharedAppTenantDomain);
            } catch (IdentityRoleManagementException e) {
                // Continue with the other roles, as a failed role must not block their deletion.
                LOG.error(String.format("Error while deleting the role %s created by organization %s for the shared " +
                        "application %s.", role.getName(), sharedAppOrgId, sharedAppId), e);
                continue;
            }
            auditOrganizationCustomRoleDeletion(role, sharedAppId, sharedAppOrgId, initiatorId,
                    "Organization custom roles disabled");
            LOG.info(String.format("Role %s created by organization %s for the shared application %s is deleted, " +
                    "as organization custom roles are disabled.", role.getName(), sharedAppOrgId,
                    sharedAppId));
        }
    }

    /**
     * Get the application roles created by the organization for the shared application, i.e. the roles of the shared
     * application which are not inherited from a main application role.
     *
     * @param sharedAppId           Shared application ID.
     * @param sharedAppTenantDomain Tenant domain of the shared application.
     * @return Application roles created by the organization.
     * @throws IdentityRoleManagementException If an error occurs while retrieving the roles.
     */
    private List<RoleBasicInfo> getOrganizationCustomRoles(String sharedAppId, String sharedAppTenantDomain)
            throws IdentityRoleManagementException {

        List<RoleBasicInfo> sharedAppRoles = roleManagementService.getRolesAssociatedWithApplication(sharedAppId,
                sharedAppTenantDomain);
        List<String> inheritedRoleIds = SharedRoleMgtUtil.filterSharedRoles(sharedAppRoles, sharedAppTenantDomain)
                .stream().map(RoleBasicInfo::getId).collect(Collectors.toList());
        return sharedAppRoles.stream()
                .filter(role -> !inheritedRoleIds.contains(role.getId()))
                .collect(Collectors.toList());
    }

    private void handleRemovedOrganizationAudienceRolesOnAppUpdate(List<RoleV2> removedOrgRolesList,
                                                                   ServiceProvider serviceProvider, String tenantDomain)
            throws OrganizationManagementException, IdentityRoleManagementException {

        if (CollectionUtils.isEmpty(removedOrgRolesList)) {
            return;
        }
        String mainAppId = serviceProvider.getApplicationResourceId();
        String mainAppOrgId = organizationManager.resolveOrganizationId(tenantDomain);
        List<SharedApplication> sharedApplications =
                orgApplicationManager.getSharedApplications(mainAppOrgId, mainAppId);
        if (CollectionUtils.isEmpty(sharedApplications)) {
            return;
        }
        for (SharedApplication sharedApplication : sharedApplications) {
            CompletableFuture.runAsync(() -> {
                String sharedAppOrgId = sharedApplication.getOrganizationId();
                try {
                    handleOrganizationAudiencedSharedRoleDeletion(
                            removedOrgRolesList, mainAppId, tenantDomain, sharedAppOrgId);
                } catch (IdentityRoleManagementException | OrganizationManagementException e) {
                    LOG.error(String.format("Exception occurred during deleting roles from organization %s",
                            sharedApplication.getOrganizationId()), e);
                } finally {
                    IdentityUtil.threadLocalProperties.get().remove(DELETING_SHARED_ROLE_IDS);
                }
            }, executorService).exceptionally(throwable -> {
                LOG.error(String.format("Exception occurred during deleting roles from organization %s",
                        sharedApplication.getOrganizationId()), throwable);
                return null;
            });
        }
    }

    private void handleAddedOrganizationAudienceRolesOnAppUpdate(List<RoleV2> addedOrgRolesList,
                                                                 ServiceProvider serviceProvider, String tenantDomain)
            throws OrganizationManagementException, IdentityRoleManagementException {

        if (CollectionUtils.isEmpty(addedOrgRolesList)) {
            return;
        }
        String mainAppId = serviceProvider.getApplicationResourceId();
        String mainAppOrgId = organizationManager.resolveOrganizationId(tenantDomain);
        List<SharedApplication> sharedApplications =
                orgApplicationManager.getSharedApplications(mainAppOrgId, mainAppId);
        if (CollectionUtils.isEmpty(sharedApplications)) {
            return;
        }

        for (SharedApplication sharedApplication : sharedApplications) {
            CompletableFuture.runAsync(() -> {
                String sharedAppOrgId = sharedApplication.getOrganizationId();
                // The roles created here are shared copies, so role listeners can skip their creation.
                IdentityUtil.threadLocalProperties.get().put(IS_SHARED_ROLE_CREATION, true);
                try {
                    String shareAppTenantDomain = organizationManager.resolveTenantDomain(sharedAppOrgId);
                    PrivilegedCarbonContext.startTenantFlow();
                    PrivilegedCarbonContext.getThreadLocalCarbonContext().setTenantDomain(shareAppTenantDomain, true);
                    createSharedRolesWithOrgAudience(addedOrgRolesList, tenantDomain, sharedAppOrgId);
                } catch (IdentityRoleManagementException | OrganizationManagementException e) {
                    LOG.error(String.format("Exception occurred while adding shared roles to organization: %s",
                            sharedApplication.getOrganizationId()), e);
                } finally {
                    PrivilegedCarbonContext.endTenantFlow();
                    IdentityUtil.threadLocalProperties.get().remove(IS_SHARED_ROLE_CREATION);
                }
            }, executorService).exceptionally(throwable -> {
                LOG.error(String.format("Exception occurred while adding shared roles to organization: %s",
                        sharedApplication.getOrganizationId()), throwable);
                return null;
            });
        }
    }

    private void createSharedRolesWithOrgAudience(List<RoleV2> rolesList, String mainAppTenantDomain,
                                                  String sharedAppOrgId)
            throws IdentityRoleManagementException, OrganizationManagementException {

        if (rolesList == null) {
            return;
        }
        String sharedAppTenantDomain = organizationManager.resolveTenantDomain(sharedAppOrgId);
        for (RoleV2 role : rolesList) {
            // Check if the role exists in the application shared org.
            boolean roleExistsInSharedOrg =
                    roleManagementService.isExistingRoleName(role.getName(), RoleConstants.ORGANIZATION,
                            sharedAppOrgId, sharedAppTenantDomain);
            Map<String, String> mainRoleToSharedRoleMappingInSharedOrg =
                    roleManagementService.getMainRoleToSharedRoleMappingsBySubOrg(
                            Collections.singletonList(role.getId()), sharedAppTenantDomain);
            boolean roleRelationshipExistsInSharedOrg =
                    MapUtils.isNotEmpty(mainRoleToSharedRoleMappingInSharedOrg);
            if (roleExistsInSharedOrg && !roleRelationshipExistsInSharedOrg) {
                /*
                 This is considered as a conflict of roles. Hence, we are logging the conflict and move forward
                 with other roles.
                */
                String username = PrivilegedCarbonContext.getThreadLocalCarbonContext().getUsername();
                String tenantDomain = PrivilegedCarbonContext.getThreadLocalCarbonContext().
                        getTenantDomain();
                AuditLog.AuditLogBuilder auditLogBuilder = new AuditLog.AuditLogBuilder(
                        IdentityUtil.getInitiatorId(username, tenantDomain),
                        LoggerUtils.Target.User.name(), role.getName(), LoggerUtils.Target.Role.name(),
                        LogConstants.UserManagement.ADD_ROLE_ACTION)
                        .data(buildAuditData(organizationManager.resolveOrganizationId(mainAppTenantDomain),
                                null, sharedAppOrgId, role.getName(), role.getId(), "Role conflict"));
                LoggerUtils.triggerAuditLogEvent(auditLogBuilder, true);
                LOG.warn(String.format("Organization %s has a non shared role with name %s, ",
                        sharedAppOrgId, role.getName()));
            } else if (!roleExistsInSharedOrg && !roleRelationshipExistsInSharedOrg) {
                // Create the role in the shared org.
                RoleBasicInfo sharedRole = roleManagementService.addRole(role.getName(), Collections.emptyList(),
                                Collections.emptyList(), Collections.emptyList(), RoleConstants.ORGANIZATION,
                                sharedAppOrgId, sharedAppTenantDomain);
                // Add relationship between main role and shared role.
                roleManagementService.addMainRoleToSharedRoleRelationship(role.getId(),
                        sharedRole.getId(), mainAppTenantDomain, sharedAppTenantDomain);
            }
        }
    }

    private void handleRemovedApplicationAudienceRolesOnAppUpdate(List<RoleV2> removedAppRolesList, String tenantDomain)
            throws IdentityRoleManagementException {

        if (CollectionUtils.isEmpty(removedAppRolesList)) {
            return;
        }
        /*
        Delete the application audience roles from parent organization. Deleting their shared roles also handled inside.
         */
        for (RoleV2 removedRole : removedAppRolesList) {
            roleManagementService.deleteRole(removedRole.getId(), tenantDomain);
        }
    }

    private void handleAddedApplicationAudienceRolesOnAppUpdate(List<RoleV2> addedAppRolesList,
                                                                ServiceProvider serviceProvider, String tenantDomain)
            throws OrganizationManagementException, IdentityRoleManagementException {

        if (CollectionUtils.isEmpty(addedAppRolesList)) {
            return;
        }
        // Get shared applications of the given main app, and share the role.
        String mainAppId = serviceProvider.getApplicationResourceId();
        String mainAppOrgId = organizationManager.resolveOrganizationId(tenantDomain);

        List<SharedApplication> sharedApplications =
                orgApplicationManager.getSharedApplications(mainAppOrgId, mainAppId);
        if (CollectionUtils.isEmpty(sharedApplications)) {
            return;
        }

        // Organizations can have their own application roles only if the main application allows it.
        boolean isOrganizationCustomRolesEnabled =
                ApplicationMgtUtil.isOrganizationCustomRolesEnabled(serviceProvider, RoleConstants.APPLICATION);
        for (RoleV2 parentRole : addedAppRolesList) {
            for (SharedApplication sharedApplication : sharedApplications) {
                String sharedAppOrgId = sharedApplication.getOrganizationId();
                String sharedAppTenantDomain = organizationManager.resolveTenantDomain(sharedAppOrgId);
                String parentAppRoleName = parentRole.getName();
                if (isOrganizationCustomRolesEnabled && roleManagementService.isExistingRoleName(parentAppRoleName,
                        RoleConstants.APPLICATION, sharedApplication.getSharedApplicationId(),
                        sharedAppTenantDomain)) {
                    /*
                     The organization has authored a role with the same name for the shared application. This is
                     considered as a conflict of roles. Hence, logging the conflict and moving forward.
                    */
                    auditApplicationRoleConflict(parentRole, tenantDomain, mainAppId, sharedAppOrgId);
                    continue;
                }
                // Create the role in the shared org.
                RoleBasicInfo subOrgRole =
                        roleManagementService.addRole(parentAppRoleName, Collections.emptyList(),
                                Collections.emptyList(), Collections.emptyList(), RoleConstants.APPLICATION,
                                sharedApplication.getSharedApplicationId(),
                                sharedAppTenantDomain);
                // Add relationship between main role and the shared role.
                roleManagementService.addMainRoleToSharedRoleRelationship(parentRole.getId(), subOrgRole.getId(),
                        tenantDomain, sharedAppTenantDomain);
            }
        }
    }

    @Override
    public boolean doPreDeleteApplication(String applicationName, String tenantDomain, String userName)
            throws IdentityApplicationManagementException {

        try {
            // If the tenant is not an organization, no need to handle shared roles.
            if (!OrganizationManagementUtil.isOrganization(tenantDomain)) {
                return true;
            }

            ServiceProvider serviceProvider = getApplicationByName(applicationName, tenantDomain);
            if (serviceProvider == null) {
                return false;
            }

            // If the application is not a fragment app in the sub organization level, no need to handle shared roles.
            if (!isFragmentApp(serviceProvider)) {
                // Given app is a sub org level application.
                return true;
            }

            String sharedAppId = serviceProvider.getApplicationResourceId();
            String sharedAppOrgId = organizationManager.resolveOrganizationId(tenantDomain);
            // Resolve the main application details.
            String mainAppId = orgApplicationManager.getMainApplicationIdForGivenSharedApp(sharedAppId, sharedAppOrgId);
            if (mainAppId == null) {
                return false;
            }
            int mainAppTenantId = applicationManagementService.getTenantIdByApp(mainAppId);
            String mainAppTenantDomain = IdentityTenantUtil.getTenantDomain(mainAppTenantId);

            String allowedAudienceForRoleAssociationInMainApp =
                    applicationManagementService.getAllowedAudienceForRoleAssociation(mainAppId, mainAppTenantDomain);
            boolean hasAppAudiencedRoles =
                    RoleConstants.APPLICATION.equalsIgnoreCase(allowedAudienceForRoleAssociationInMainApp);
            if (hasAppAudiencedRoles) {
                if (ApplicationMgtUtil.isOrganizationCustomRolesEnabled(
                        applicationManagementService.getApplicationByResourceId(mainAppId, mainAppTenantDomain),
                        RoleConstants.APPLICATION)) {
                    auditOrganizationCustomRolesDeletion(sharedAppId, tenantDomain, sharedAppOrgId);
                }
                // Handle role deletion in application deletion post actions.
                return true;
            }

            // Handing organization audienced roles associated case.
            List<RoleV2> associatedRolesOfMainApplication = applicationManagementService
                    .getAssociatedRolesOfApplication(mainAppId, mainAppTenantDomain);
            Object previousDeletingSharedRoleIds =
                    IdentityUtil.threadLocalProperties.get().get(DELETING_SHARED_ROLE_IDS);
            try {
                handleOrganizationAudiencedSharedRoleDeletion(associatedRolesOfMainApplication, mainAppId,
                        mainAppTenantDomain, sharedAppOrgId);
            } finally {
                OrgApplicationManagerUtil.restoreThreadLocalProperty(DELETING_SHARED_ROLE_IDS,
                        previousDeletingSharedRoleIds);
            }
        } catch (OrganizationManagementException | IdentityRoleManagementException e) {
            throw new IdentityApplicationManagementException(
                    "Error while deleting organization roles associated to the app.", e);
        }
        return super.doPreDeleteApplication(applicationName, tenantDomain, userName);
    }

    private void handleOrganizationAudiencedSharedRoleDeletion(List<RoleV2> rolesList, String mainApplicationId,
                                                               String mainApplicationTenantDomain,
                                                               String sharedAppOrgId)
            throws IdentityRoleManagementException, OrganizationManagementException {

        String mainApplicationOrgId = organizationManager.resolveOrganizationId(mainApplicationTenantDomain);
        if (mainApplicationOrgId == null) {
            mainApplicationOrgId = SUPER_ORG_ID;
        }
        String sharedAppTenantDomain = organizationManager.resolveTenantDomain(sharedAppOrgId);
        List<String> mainAppRoleIds =
                rolesList.stream().map(RoleV2::getId).collect(Collectors.toList());
        Map<String, String> mainRoleToSharedRoleMappingsInSubOrg =
                roleManagementService.getMainRoleToSharedRoleMappingsBySubOrg(mainAppRoleIds, sharedAppTenantDomain);
        // Callers restore DELETING_SHARED_ROLE_IDS once these shared roles are deleted.
        OrgApplicationManagerUtil.markSharedRolesForDeletion(mainRoleToSharedRoleMappingsInSubOrg.values());

        // Get each role associated applications.
        for (String mainAppRoleId : mainAppRoleIds) {
            List<String> associatedApplicationsIds;
            try {
                PrivilegedCarbonContext.startTenantFlow();
                PrivilegedCarbonContext.getThreadLocalCarbonContext()
                        .setTenantDomain(mainApplicationTenantDomain, true);
                associatedApplicationsIds = roleManagementService.getAssociatedApplicationByRoleId(mainAppRoleId,
                        mainApplicationTenantDomain);
            } finally {
                PrivilegedCarbonContext.endTenantFlow();
            }
            String sharedRoleId = mainRoleToSharedRoleMappingsInSubOrg.get(mainAppRoleId);
            if (StringUtils.isBlank(sharedRoleId)) {
                // There is no role available in the shared org. May be due to role creation issue.
                continue;
            }
            /*
            If this private method is called from application update post listener, the role already removed
            from the application. associatedApplicationsIds is empty means there are no any other applications.

             If this private method is called from application deletion post listener,
             and if the only associated application is the main app in this flow, this condition is satisfied.
             Hence, deleting the shared roles.
             */
            if (CollectionUtils.isEmpty(associatedApplicationsIds) || (associatedApplicationsIds.size() == 1 &&
                    mainApplicationId.equals(associatedApplicationsIds.get(0)))) {
                try {
                    PrivilegedCarbonContext.startTenantFlow();
                    PrivilegedCarbonContext.getThreadLocalCarbonContext().setTenantDomain(sharedAppTenantDomain, true);
                    roleManagementService.deleteRole(sharedRoleId, sharedAppTenantDomain);
                } finally {
                    PrivilegedCarbonContext.endTenantFlow();
                }
            } else if (associatedApplicationsIds.size() > 1) {
                boolean isRoleUsedByAnotherSharedApp = false;
                for (String associatedApplicationId : associatedApplicationsIds) {
                    if (associatedApplicationId.equals(mainApplicationId)) {
                        continue;
                    }
                    boolean applicationSharedWithGivenOrganization =
                            orgApplicationManager.isApplicationSharedWithGivenOrganization(associatedApplicationId,
                                    mainApplicationOrgId, sharedAppOrgId);
                    if (applicationSharedWithGivenOrganization) {
                        isRoleUsedByAnotherSharedApp = true;
                        break;
                    }
                }
                if (!isRoleUsedByAnotherSharedApp) {
                    // Delete the role in org.
                    roleManagementService.deleteRole(sharedRoleId, sharedAppTenantDomain);
                }
            }
        }
    }

    private ServiceProvider getApplicationByName(String name, String tenantDomain)
            throws IdentityApplicationManagementException {

        return applicationManagementService.getServiceProvider(name, tenantDomain);
    }

    @Override
    public boolean doPostGetAllowedAudienceForRoleAssociation(AssociatedRolesConfig allowedAudienceForRoleAssociation,
                                                              String applicationUUID, String tenantDomain)
            throws IdentityApplicationManagementException {

        String mainAppId = applicationManagementService.getMainAppId(applicationUUID);
        // If the main application id is null, then this is the main application. We can skip this operation
        // based on that.
        if (StringUtils.isEmpty(mainAppId)) {
            return true;
        }
        // Resolve the allowed audience for associated roles of shared application from main application details.
        int mainAppTenantId = applicationManagementService.getTenantIdByApp(mainAppId);
        String mainAppTenantDomain = IdentityTenantUtil.getTenantDomain(mainAppTenantId);
        String resolvedAllowedAudienceFromMainApp =
                applicationManagementService.getAllowedAudienceForRoleAssociation(mainAppId, mainAppTenantDomain);
        allowedAudienceForRoleAssociation.setAllowedAudience(resolvedAllowedAudienceFromMainApp);
        return true;
    }

    @Override
    public boolean doPostGetAssociatedRolesOfApplication(List<RoleV2> associatedRolesOfApplication,
                                                         String applicationUUID, String tenantDomain)
            throws IdentityApplicationManagementException {

        try {
            String mainAppId = applicationManagementService.getMainAppId(applicationUUID);
            // If the main application id is null, then this is the main application. We can skip this operation based
            // on that.
            if (StringUtils.isEmpty(mainAppId)) {
                return true;
            }
            // Resolve the associated roles of shared application from main application details.
            int mainAppTenantId = applicationManagementService.getTenantIdByApp(mainAppId);
            String mainAppTenantDomain = IdentityTenantUtil.getTenantDomain(mainAppTenantId);
            /*
             When the main application enables organization custom roles, the roles of a shared application are
             resolved by the role audience. They include the roles shared from the main application and the roles
             created by the organization.
             */
            ServiceProvider mainApplication =
                    applicationManagementService.getApplicationByResourceId(mainAppId, mainAppTenantDomain);
            if (ApplicationMgtUtil.isOrganizationCustomRolesEnabled(mainApplication, RoleConstants.APPLICATION)) {
                associatedRolesOfApplication.clear();
                associatedRolesOfApplication.addAll(OrgApplicationManagerUtil.getRolesOfSharedApplication(
                        applicationUUID, tenantDomain));
                return true;
            }
            if (ApplicationMgtUtil.isOrganizationCustomRolesEnabled(mainApplication, RoleConstants.ORGANIZATION)) {
                associatedRolesOfApplication.clear();
                associatedRolesOfApplication.addAll(
                        OrgApplicationManagerUtil.getOrganizationRoles(tenantDomain));
                return true;
            }
            List<RoleV2> resolvedAssociatedRolesFromMainApp =
                    applicationManagementService.getAssociatedRolesOfApplication(mainAppId, mainAppTenantDomain);
            List<String> mainAppRoleIds =
                    resolvedAssociatedRolesFromMainApp.stream().map(RoleV2::getId).collect(Collectors.toList());
            Map<String, String> mainRoleToSharedRoleMappingsInSubOrg =
                    roleManagementService.getMainRoleToSharedRoleMappingsBySubOrg(mainAppRoleIds, tenantDomain);
            List<RoleV2> associatedRolesOfSharedApplication = mainRoleToSharedRoleMappingsInSubOrg.entrySet().stream()
                    .map(entry -> {
                        String sharedRoleId = entry.getValue();
                        String mainRoleId = entry.getKey();

                        // Find the main role by ID and retrieve its name.
                        String mainRoleName = resolvedAssociatedRolesFromMainApp.stream()
                                .filter(role -> role.getId().equals(mainRoleId))
                                .findFirst()
                                .map(RoleV2::getName)
                                .orElse(null);

                        RoleV2 sharedRole = new RoleV2();
                        sharedRole.setId(sharedRoleId);
                        sharedRole.setName(mainRoleName);
                        return sharedRole;
                    })
                    .collect(Collectors.toList());
            associatedRolesOfApplication.clear();
            associatedRolesOfApplication.addAll(associatedRolesOfSharedApplication);
        } catch (IdentityRoleManagementException e) {
            throw new IdentityApplicationManagementException(String.format(
                    "Error while fetching the allowed audience for role association of application with: %s.",
                    applicationUUID), e);
        }
        return true;

    }

    /**
     * Audit and log a conflict where an organization has authored an application role for a shared application with
     * the same name as a main application role being shared.
     */
    private void auditApplicationRoleConflict(RoleV2 mainRole, String mainAppTenantDomain, String mainAppId,
                                              String sharedAppOrgId) throws OrganizationManagementException {

        String username = PrivilegedCarbonContext.getThreadLocalCarbonContext().getUsername();
        String tenantDomain = PrivilegedCarbonContext.getThreadLocalCarbonContext().getTenantDomain();
        AuditLog.AuditLogBuilder auditLogBuilder = new AuditLog.AuditLogBuilder(
                IdentityUtil.getInitiatorId(username, tenantDomain),
                LoggerUtils.Target.User.name(), mainRole.getName(), LoggerUtils.Target.Role.name(),
                LogConstants.UserManagement.ADD_ROLE_ACTION)
                .data(buildAuditData(organizationManager.resolveOrganizationId(mainAppTenantDomain), mainAppId,
                        sharedAppOrgId, mainRole.getName(), mainRole.getId(), "Role conflict"));
        LoggerUtils.triggerAuditLogEvent(auditLogBuilder, true);
        LOG.warn(String.format("Organization %s has a non shared application role with name %s.", sharedAppOrgId,
                mainRole.getName()));
    }

    /**
     * Audit the application roles created by the organization for a shared application, which are deleted along with
     * the shared application.
     */
    private void auditOrganizationCustomRolesDeletion(String sharedAppId, String sharedAppTenantDomain,
                                                      String sharedAppOrgId)
            throws IdentityRoleManagementException {

        List<RoleBasicInfo> organizationCustomRoles = getOrganizationCustomRoles(sharedAppId,
                sharedAppTenantDomain);
        if (organizationCustomRoles.isEmpty()) {
            return;
        }
        String initiatorId = IdentityUtil.getInitiatorId(
                PrivilegedCarbonContext.getThreadLocalCarbonContext().getUsername(),
                PrivilegedCarbonContext.getThreadLocalCarbonContext().getTenantDomain());
        for (RoleBasicInfo role : organizationCustomRoles) {
            auditOrganizationCustomRoleDeletion(role, sharedAppId, sharedAppOrgId, initiatorId,
                    "Shared application deleted");
            LOG.info(String.format("Role %s created by organization %s for the shared application %s is deleted " +
                    "with the application.", role.getName(), sharedAppOrgId, sharedAppId));
        }
    }

    /**
     * Audit the deletion of an application role created by the organization for a shared application.
     *
     * @param role           Deleted role.
     * @param sharedAppId    Shared application ID.
     * @param sharedAppOrgId Organization ID of the shared application.
     * @param initiatorId    ID of the initiator of the deletion.
     * @param reason         Reason for the deletion.
     */
    private void auditOrganizationCustomRoleDeletion(RoleBasicInfo role, String sharedAppId, String sharedAppOrgId,
                                                     String initiatorId, String reason) {

        Map<String, String> auditData = new HashMap<>();
        auditData.put(RoleConstants.SHARED_ORG_ID, sharedAppOrgId);
        auditData.put(RoleConstants.PARENT_APP_ID, sharedAppId);
        auditData.put(RoleConstants.CONFLICT_ROLE_ID, role.getId());
        auditData.put(RoleConstants.CONFLICT_ROLE_NAME, role.getName());
        auditData.put(RoleConstants.FAILURE_REASON, reason);
        AuditLog.AuditLogBuilder auditLogBuilder = new AuditLog.AuditLogBuilder(initiatorId,
                LoggerUtils.Target.User.name(), role.getName(), LoggerUtils.Target.Role.name(),
                LogConstants.UserManagement.DELETE_ROLE_ACTION).data(auditData);
        LoggerUtils.triggerAuditLogEvent(auditLogBuilder, true);
    }

    private static boolean isFragmentApp(ServiceProvider serviceProvider) {

        return Arrays.stream(serviceProvider.getSpProperties())
                .anyMatch(property -> IS_FRAGMENT_APP.equals(property.getName()) &&
                        Boolean.parseBoolean(property.getValue()));
    }

    private Map<String, String> buildAuditData(String parentOrganizationId, String parentApplicationId,
                                               String sharedOrganizationId, String roleName, String roleId,
                                               String failureReason) {

        Map<String, String> auditData = new HashMap<>();
        auditData.put(RoleConstants.PARENT_ORG_ID, parentOrganizationId);
        auditData.put(RoleConstants.PARENT_APP_ID, parentApplicationId);
        auditData.put(RoleConstants.SHARED_ORG_ID, sharedOrganizationId);
        auditData.put(RoleConstants.CONFLICT_ROLE_ID, roleId);
        auditData.put(RoleConstants.CONFLICT_ROLE_NAME, roleName);
        auditData.put(RoleConstants.FAILURE_REASON, failureReason);
        return auditData;
    }
}
