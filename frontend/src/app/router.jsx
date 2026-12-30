import { ApplicantOverview } from "../features/applicant/ApplicantOverview.jsx";
import { createBrowserRouter, Navigate } from "react-router-dom";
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

async function loadApplicantInterviews() {
  const { ApplicantInterviews } = await import("../features/interviews/ApplicantInterviews.jsx");
  return { Component: ApplicantInterviews };
}

async function loadApplicantRound() {
  const { ApplicantRound } = await import("../features/interviews/ApplicantInterviews.jsx");
  return { Component: ApplicantRound };
}

async function loadRecruiterInterviews() {
  const { RecruiterInterviews } = await import("../features/interviews/RecruiterInterviews.jsx");
  return { Component: RecruiterInterviews };
}

async function loadRecruiterRound() {
  const { RecruiterRound } = await import("../features/interviews/RecruiterInterviews.jsx");
  return { Component: RecruiterRound };
}

async function loadApplicantOffers() {
  const { ApplicantOffers } = await import("../features/offers/ApplicantOffers.jsx");
  return { Component: ApplicantOffers };
}

async function loadApplicantOffer() {
  const { ApplicantOfferDetail } = await import("../features/offers/ApplicantOffers.jsx");
  return { Component: ApplicantOfferDetail };
}

async function loadRecruiterOffers() {
  const { RecruiterOffers } = await import("../features/offers/RecruiterOffers.jsx");
  return { Component: RecruiterOffers };
}

async function loadRecruiterOffer() {
  const { RecruiterOfferDetail } = await import("../features/offers/RecruiterOffers.jsx");
  return { Component: RecruiterOfferDetail };
}

async function loadDashboard() {
  const { JobDashboard } = await import("../features/recruiter/jobs/JobDashboard.jsx");
  return { Component: JobDashboard };
}

async function loadJob() {
  const { JobPage } = await import("../features/recruiter/jobs/JobPage.jsx");
  return { Component: JobPage };
}

async function loadEditor() {
  const { JobPage } = await import("../features/recruiter/jobs/JobPage.jsx");
  return { element: <JobPage edit /> };
}

async function loadRecruiterApplications() {
  const { RecruiterApplicationsPage } = await import("../features/recruiter/applications/RecruiterApplicationsPage.jsx");
  return { Component: RecruiterApplicationsPage };
}

async function loadRecruiterApplication() {
  const { RecruiterApplicationPage } = await import("../features/recruiter/applications/RecruiterApplicationPage.jsx");
  return { Component: RecruiterApplicationPage };
}

async function loadDiscovery() {
  const { DiscoveryPage } = await import("../features/discovery/DiscoveryPage.jsx");
  return { Component: DiscoveryPage };
}

async function loadListing() {
  const { ListingPage } = await import("../features/discovery/ListingPage.jsx");
  return { Component: ListingPage };
}

async function loadApplications() {
  const { ApplicationsPage } = await import("../features/applicant/applications/ApplicationsPage.jsx");
  return { Component: ApplicationsPage };
}

async function loadApplication() {
  const { ApplicationPage } = await import("../features/applicant/applications/ApplicationPage.jsx");
  return { Component: ApplicationPage };
}

async function loadApply() {
  const { ApplyPage } = await import("../features/applicant/applications/ApplyPage.jsx");
  return { Component: ApplyPage };
}

export const router = createBrowserRouter([
  {
    element: <PublicLayout />,
    children: [
      { path: "/", element: <HomePage /> },
      { path: "/jobs", lazy: loadDiscovery },
      { path: "/jobs/:jobId", lazy: loadListing },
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
        element: <PlaceholderPage title="Forgot Password" />,
      },
      {
        path: "/reset-password",
        element: <PlaceholderPage title="Reset Password" />,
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
            element: <ApplicantOverview />,
          },
          { path: "jobs", lazy: loadDiscovery },
          { path: "jobs/:jobId", lazy: loadListing },
          { path: "jobs/:jobId/apply", lazy: loadApply },
          { path: "applications", lazy: loadApplications },
          { path: "applications/:applicationId", lazy: loadApplication },
          { path: "interviews", lazy: loadApplicantInterviews },
          { path: "interviews/:interviewId", lazy: loadApplicantRound },
          { path: "offers", lazy: loadApplicantOffers },
          { path: "offers/:offerId", lazy: loadApplicantOffer },
          {
            path: "profile",
            element: <ProfilePage />,
          },
          { path: "resumes", element: <ResumePage /> },
          { path: "resumes/:resumeId/versions/:versionId/extract/:parseId?", element: <ResumeParsingPage /> },
          {
            path: "settings",
            element: <PlaceholderPage title="Account Settings" />,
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
          { index: true, element: <Navigate replace to="/recruiter/jobs" /> },
          { path: "jobs", lazy: loadDashboard },
          { path: "jobs/new", lazy: loadJob },
          { path: "jobs/:jobId", lazy: loadJob },
          { path: "jobs/:jobId/edit", lazy: loadEditor },
          { path: "jobs/:jobId/applications", lazy: loadRecruiterApplications },
          { path: "jobs/:jobId/applications/:applicationId", lazy: loadRecruiterApplication },
          {
            path: "candidates",
            element: <PlaceholderPage title="Candidate Pipeline" />,
          },
          { path: "interviews", lazy: loadRecruiterInterviews },
          { path: "interviews/:interviewId", lazy: loadRecruiterRound },
          { path: "offers", lazy: loadRecruiterOffers },
          { path: "offers/:offerId", lazy: loadRecruiterOffer },
          {
            path: "company",
            element: <PlaceholderPage title="Company Profile" />,
          },
          {
            path: "analytics",
            element: <PlaceholderPage title="Analytics" />,
          },
          {
            path: "settings",
            element: <PlaceholderPage title="Account Settings" />,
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
            element: <PlaceholderPage title="Admin Overview" />,
          },
          {
            path: "users",
            element: <PlaceholderPage title="Users & Roles" />,
          },
          {
            path: "moderation",
            element: <PlaceholderPage title="Moderation & Audit" />,
          },
          {
            path: "settings",
            element: <PlaceholderPage title="Platform Settings" />,
          },
        ],
      },
    ],
  },
  { path: "*", element: <NotFoundPage /> },
]);
