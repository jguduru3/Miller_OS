import type { MessageKey } from '../i18n/messages';

/** Display names for the roles in the access policy. */
export const ROLE_LABEL: Record<string, MessageKey> = {
  OWNER: 'Owner', MILL_MANAGER: 'Mill manager', PURCHASE_MANAGER: 'Purchase / office', PRODUCTION_MANAGER: 'Production manager', QC_MANAGER: 'QC lab',
  STORE_MANAGER: 'Store / yard', WEIGHBRIDGE_OPERATOR: 'Weighbridge operator', GATE_WATCHMAN: 'Gate watchman', ACCOUNTANT: 'Accountant', CA: 'Chartered accountant',
  MAINTENANCE: 'Maintenance', SALES: 'Sales', PLATFORM_ADMIN: 'Platform admin',
};
