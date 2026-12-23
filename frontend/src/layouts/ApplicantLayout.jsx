import {
  Briefcase,
  Calendar,
  FileCheck,
  FileText,
  Files,
  LayoutDashboard,
  Settings,
  User,
} from "lucide-react";
import { PortalLayout } from "./PortalLayout.jsx";

const APPLICANT_NAV_GROUPS = [
  {
    heading: "Workspace",
    items: [
      { to: "/applicant", label: "Overview", icon: LayoutDashboard, end: true },
      { to: "/applicant/jobs", label: "Job Search", icon: Briefcase },
      { to: "/applicant/applications", label: "Applications", icon: FileText },
      { to: "/applicant/interviews", label: "Interviews", icon: Calendar },
      { to: "/applicant/offers", label: "Offers", icon: FileCheck },
    ],
  },
  {
    heading: "Account",
    items: [
      { to: "/applicant/profile", label: "My Profile", icon: User },
      { to: "/applicant/resumes", label: "My Resumes", icon: Files },
      { to: "/applicant/settings", label: "Settings", icon: Settings },
    ],
  },
];

export function ApplicantLayout() {
  return (
    <PortalLayout
      portalLabel="Applicant"
      portalTag="Candidate"
      variant="applicant"
      navGroups={APPLICANT_NAV_GROUPS}
    />
  );
}
