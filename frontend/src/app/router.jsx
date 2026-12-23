import { createBrowserRouter } from "react-router-dom";
import { ProfilePage } from "../features/applicant/profile/ProfilePage.jsx";
import { ResumePage } from "../features/applicant/resumes/ResumePage.jsx";
import { ResumeParsingPage } from "../features/applicant/resumes/parsing/ResumeParsingPage.jsx";
import { LoginPage } from "../features/auth/LoginPage.jsx";
import { RegisterPage } from "../features/auth/RegisterPage.jsx";
import { VerifyEmailPage } from "../features/auth/VerifyEmailPage.jsx";
import { AdminLayout } from "../layouts/AdminLayout.jsx";
import { ApplicantLayout } from "../layouts/ApplicantLayout.jsx";
import { PublicLayout } from "../layouts/PublicLayout.jsx";
import { RecruiterLayout } from "../layouts/RecruiterLayout.jsx";
import { HomePage } from "../pages/HomePage.jsx";
import { NotFoundPage } from "./NotFoundPage.jsx";
import { PlaceholderPage } from "./PlaceholderPage.jsx";
import { ProtectedRoute } from "./ProtectedRoute.jsx";
import { PublicOnlyRoute } from "./PublicOnlyRoute.jsx";

export const router = createBrowserRouter([
  {
    element: <PublicLayout />,
    children: [
      { path: "/", element: <HomePage /> },
      {
        path: "/jobs",
        element: (
          <PlaceholderPage
            contained
            title="Public Job Listings"
            milestone="Milestone F7 (Phase 4 Backend)"
            description="Search and browse open roles."
          />
        ),
      },
      {
        element: <PublicOnlyRoute />,
        children: [
          { path: "/login", element: <LoginPage /> },
          { path: "/register", element: <RegisterPage /> },
        ],
      },
      { path: "/verify-email", element: <VerifyEmailPage /> },
      {
        path: "/forgot-password",
        element: (
          <PlaceholderPage
            contained
            title="Forgot Password"
            milestone="Milestone F2 (Authentication Integration)"
          />
        ),
      },
      {
        path: "/reset-password",
        element: (
          <PlaceholderPage
            contained
            title="Reset Password"
            milestone="Milestone F2 (Authentication Integration)"
          />
        ),
      },
    ],
  },
  {
    path: "/applicant",
    element: <ProtectedRoute allowedRoles={["APPLICANT"]} />,
    children: [
      {
        element: <ApplicantLayout />,
        children: [
          {
            index: true,
            element: (
              <PlaceholderPage
                title="Applicant Overview"
                milestone="Milestone F5+ (Applicant Modules)"
              />
            ),
          },
          {
            path: "jobs",
            element: <PlaceholderPage title="Job Search" milestone="Milestone F7" />,
          },
          {
            path: "applications",
            element: <PlaceholderPage title="My Applications" milestone="Milestone F8" />,
          },
          {
            path: "interviews",
            element: <PlaceholderPage title="Interviews" milestone="Milestone F9" />,
          },
          {
            path: "offers",
            element: <PlaceholderPage title="Offers" milestone="Milestone F9" />,
          },
          {
            path: "profile",
            element: <ProfilePage />,
          },
          { path: "resumes", element: <ResumePage /> },
          { path: "resumes/:resumeId/versions/:versionId/extract/:parseId?", element: <ResumeParsingPage /> },
          {
            path: "settings",
            element: <PlaceholderPage title="Account Settings" milestone="Milestone F2" />,
          },
        ],
      },
    ],
  },
  {
    path: "/recruiter",
    element: <ProtectedRoute allowedRoles={["RECRUITER"]} />,
    children: [
      {
        element: <RecruiterLayout />,
        children: [
          {
            index: true,
            element: (
              <PlaceholderPage
                title="Recruiter Overview"
                milestone="Milestone F6+ (Recruiter Modules)"
              />
            ),
          },
          {
            path: "jobs",
            element: <PlaceholderPage title="Job Postings" milestone="Milestone F7" />,
          },
          {
            path: "candidates",
            element: <PlaceholderPage title="Candidate Pipeline" milestone="Milestone F8" />,
          },
          {
            path: "interviews",
            element: <PlaceholderPage title="Interviews" milestone="Milestone F9" />,
          },
          {
            path: "offers",
            element: <PlaceholderPage title="Offers" milestone="Milestone F9" />,
          },
          {
            path: "company",
            element: <PlaceholderPage title="Company Profile" milestone="Milestone F6" />,
          },
          {
            path: "analytics",
            element: <PlaceholderPage title="Analytics" milestone="Phase 10 Backend" />,
          },
          {
            path: "settings",
            element: <PlaceholderPage title="Account Settings" milestone="Milestone F2" />,
          },
        ],
      },
    ],
  },
  {
    path: "/admin",
    element: <ProtectedRoute allowedRoles={["ADMIN"]} />,
    children: [
      {
        element: <AdminLayout />,
        children: [
          {
            index: true,
            element: (
              <PlaceholderPage
                title="Admin Overview"
                milestone="Milestone F12 (Phase 12 Backend)"
              />
            ),
          },
          {
            path: "users",
            element: <PlaceholderPage title="Users & Roles" milestone="Milestone F12" />,
          },
          {
            path: "moderation",
            element: <PlaceholderPage title="Moderation & Audit" milestone="Milestone F12" />,
          },
          {
            path: "settings",
            element: <PlaceholderPage title="Platform Settings" milestone="Milestone F12" />,
          },
        ],
      },
    ],
  },
  { path: "*", element: <NotFoundPage /> },
]);
