import { Link } from "react-router-dom";
import { RequestState } from "./ApplicationState.jsx";
import { useApplicationEntry } from "./useApplication.js";

export function ApplicationEntry({ jobId }) {
  const { data, error, reload } = useApplicationEntry(jobId);
  if (!data) return <RequestState label="Checking application status" error={error} retry={reload} />;
  return <Link className="nk-btn nk-btn--primary nk-btn--md" to={data.applicationId
    ? "/applicant/applications/" + data.applicationId : "/applicant/jobs/" + jobId + "/apply"}>
    {data.applicationId ? "View application" : "Apply now"}
  </Link>;
}

export function DuplicateApplicationLink({ jobId }) {
  const { data } = useApplicationEntry(jobId);
  return data?.applicationId
    ? <Link to={"/applicant/applications/" + data.applicationId}>View application</Link>
    : <Link to="/applicant/applications">My Applications</Link>;
}
