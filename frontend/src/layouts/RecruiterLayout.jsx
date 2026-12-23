import {
  BarChart3,
  Briefcase,
  Building2,
  Calendar,
  FileCheck,
  LayoutDashboard,
  Settings,
  Users,
} from "lucide-react";
import { PortalLayout } from "./PortalLayout.jsx";

const RECRUITER_NAV_GROUPS = [
  {
    heading: "Hiring",
    items: [
      { to: "/recruiter", label: "Overview", icon: LayoutDashboard, end: true },
      { to: "/recruiter/jobs", label: "Job Postings", icon: Briefcase },
      { to: "/recruiter/candidates", label: "Candidates", icon: Users },
      { to: "/recruiter/interviews", label: "Interviews", icon: Calendar },
      { to: "/recruiter/offers", label: "Offers", icon: FileCheck },
    ],
  },
  {
    heading: "Organization",
    items: [
      { to: "/recruiter/company", label: "Company", icon: Building2 },
      { to: "/recruiter/analytics", label: "Analytics", icon: BarChart3 },
      { to: "/recruiter/settings", label: "Settings", icon: Settings },
    ],
  },
];

export function RecruiterLayout() {
  return (
    <PortalLayout
      portalLabel="Recruiter"
      portalTag="Hiring Team"
      variant="recruiter"
      navGroups={RECRUITER_NAV_GROUPS}
    />
  );
}
