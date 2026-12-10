/*
 * Copyright (c) 2026, WSO2 LLC. (http://www.wso2.com).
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

import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.wso2.carbon.identity.core.util.IdentityUtil;
import org.wso2.carbon.identity.organization.management.application.internal.OrgApplicationMgtDataHolder;
import org.wso2.carbon.identity.role.v2.mgt.core.RoleManagementService;
import org.wso2.carbon.identity.role.v2.mgt.core.exception.IdentityRoleManagementException;
import org.wso2.carbon.identity.role.v2.mgt.core.model.RoleBasicInfo;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;
import static org.wso2.carbon.identity.organization.management.ext.Constants.DELETING_SHARED_ROLE_IDS;

/**
 * Unit tests for marking shared roles for deletion in {@link OrgApplicationManagerUtil}.
 */
public class OrgApplicationManagerUtilTest {

    private static final String SHARED_APP_ID = "shared-app-id";
    private static final String SHARED_TENANT_DOMAIN = "sub-org-tenant";
    private static final String SHARED_ROLE_ID = "shared-role-id";
    private static final String ORG_ROLE_ID = "org-authored-role-id";
    private static final String OTHER_SHARED_ROLE_ID = "other-shared-role-id";

    @Mock
    private RoleManagementService roleManagementService;

    private RoleManagementService originalRoleManagementService;
    private AutoCloseable mocks;

    @BeforeMethod
    public void setUp() {

        mocks = MockitoAnnotations.openMocks(this);
        originalRoleManagementService = OrgApplicationMgtDataHolder.getInstance().getRoleManagementServiceV2();
        OrgApplicationMgtDataHolder.getInstance().setRoleManagementServiceV2(roleManagementService);
        IdentityUtil.threadLocalProperties.get().clear();
    }

    @AfterMethod
    public void tearDown() throws Exception {

        IdentityUtil.threadLocalProperties.get().clear();
        OrgApplicationMgtDataHolder.getInstance().setRoleManagementServiceV2(originalRoleManagementService);
        mocks.close();
    }

    @Test
    public void testMarkSharedApplicationRolesMarksOnlySharedRoles() throws Exception {

        when(roleManagementService.getRolesAssociatedWithApplication(SHARED_APP_ID, SHARED_TENANT_DOMAIN))
                .thenReturn(Arrays.asList(new RoleBasicInfo(SHARED_ROLE_ID, "shared"),
                        new RoleBasicInfo(ORG_ROLE_ID, "own")));
        when(roleManagementService.getSharedRoleToMainRoleMappingsBySubOrg(
                Arrays.asList(SHARED_ROLE_ID, ORG_ROLE_ID), SHARED_TENANT_DOMAIN))
                .thenReturn(Collections.singletonMap(SHARED_ROLE_ID, "main-role-id"));

        OrgApplicationManagerUtil.markSharedApplicationRolesForDeletion(SHARED_APP_ID, SHARED_TENANT_DOMAIN);

        assertEquals(markedRoleIds(), Collections.singleton(SHARED_ROLE_ID));
    }

    @Test
    public void testMarkSharedApplicationRolesWithoutRoles() throws Exception {

        when(roleManagementService.getRolesAssociatedWithApplication(SHARED_APP_ID, SHARED_TENANT_DOMAIN))
                .thenReturn(Collections.emptyList());

        OrgApplicationManagerUtil.markSharedApplicationRolesForDeletion(SHARED_APP_ID, SHARED_TENANT_DOMAIN);

        verify(roleManagementService, never()).getSharedRoleToMainRoleMappingsBySubOrg(any(), any());
        assertFalse(IdentityUtil.threadLocalProperties.get().containsKey(DELETING_SHARED_ROLE_IDS));
    }

    @Test
    public void testMarkSharedApplicationRolesWhenRoleLookupFails() throws Exception {

        when(roleManagementService.getRolesAssociatedWithApplication(SHARED_APP_ID, SHARED_TENANT_DOMAIN))
                .thenThrow(new IdentityRoleManagementException("error"));

        OrgApplicationManagerUtil.markSharedApplicationRolesForDeletion(SHARED_APP_ID, SHARED_TENANT_DOMAIN);

        assertFalse(IdentityUtil.threadLocalProperties.get().containsKey(DELETING_SHARED_ROLE_IDS));
    }

    @Test
    public void testMarkSharedRolesKeepsEarlierMarksAndReplacesStoredSet() {

        Set<String> earlierMarks = new HashSet<>(Collections.singletonList(OTHER_SHARED_ROLE_ID));
        IdentityUtil.threadLocalProperties.get().put(DELETING_SHARED_ROLE_IDS, earlierMarks);

        OrgApplicationManagerUtil.markSharedRolesForDeletion(Collections.singletonList(SHARED_ROLE_ID));

        assertEquals(markedRoleIds(), new HashSet<>(Arrays.asList(SHARED_ROLE_ID, OTHER_SHARED_ROLE_ID)));
        // The set read before marking is unchanged, so restoring it drops only the new marks.
        assertEquals(earlierMarks, Collections.singleton(OTHER_SHARED_ROLE_ID));
        OrgApplicationManagerUtil.restoreThreadLocalProperty(DELETING_SHARED_ROLE_IDS, earlierMarks);
        assertSame(IdentityUtil.threadLocalProperties.get().get(DELETING_SHARED_ROLE_IDS), earlierMarks);
    }

    @Test
    public void testRestoreThreadLocalPropertyRemovesValueNotSetBefore() {

        OrgApplicationManagerUtil.markSharedRolesForDeletion(Collections.singletonList(SHARED_ROLE_ID));

        OrgApplicationManagerUtil.restoreThreadLocalProperty(DELETING_SHARED_ROLE_IDS, null);

        assertFalse(IdentityUtil.threadLocalProperties.get().containsKey(DELETING_SHARED_ROLE_IDS));
    }

    private Set<String> markedRoleIds() {

        Object marked = IdentityUtil.threadLocalProperties.get().get(DELETING_SHARED_ROLE_IDS);
        assertTrue(marked instanceof Collection);
        Set<String> markedRoleIds = new HashSet<>();
        for (Object roleId : (Collection<?>) marked) {
            markedRoleIds.add(String.valueOf(roleId));
        }
        return markedRoleIds;
    }
}
