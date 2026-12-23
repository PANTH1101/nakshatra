export function getPortalPathForRole(role) {
  switch (role) {
    case "APPLICANT":
      return "/applicant";
    case "RECRUITER":
      return "/recruiter";
    case "ADMIN":
      return "/admin";
    default:
      return "/";
  }
}
