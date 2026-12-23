import { LayoutDashboard, Settings, ShieldAlert, Users } from "lucide-react";
import { PortalLayout } from "./PortalLayout.jsx";

const ADMIN_NAV_GROUPS = [
  {
    heading: "Operations",
    items: [
      { to: "/admin", label: "Overview", icon: LayoutDashboard, end: true },
      { to: "/admin/users", label: "Users & Roles", icon: Users },
      { to: "/admin/moderation", label: "Moderation & Audit", icon: ShieldAlert },
    ],
  },
  {
    heading: "System",
    items: [
      { to: "/admin/settings", label: "Platform Settings", icon: Settings },
    ],
  },
];

export function AdminLayout() {
  return (
    <PortalLayout
      portalLabel="Admin Console"
      portalTag="Admin"
      variant="admin"
      navGroups={ADMIN_NAV_GROUPS}
    />
  );
}
