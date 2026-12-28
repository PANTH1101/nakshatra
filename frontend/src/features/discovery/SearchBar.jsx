import { MapPin, Search } from "lucide-react";
import { useNavigate } from "react-router-dom";
import { Button } from "../../components/index.js";
import { queryString, textLimits } from "./discoveryApi.js";
import "./SearchBar.css";

export function SearchBar({ path = "/jobs", values = {} }) {
  const navigate = useNavigate();
  function submit(event) {
    event.preventDefault();
    const fields = Object.fromEntries(new FormData(event.currentTarget));
    navigate(path + queryString({ ...values, ...fields, page: 0 }));
  }
  return <form className="job-search" role="search" aria-label="Job search" action={path} method="get" onSubmit={submit}>
    <label>
      <Search size={20} aria-hidden="true" />
      <input type="search" name="q" aria-label="Job title, company or skill" maxLength={textLimits.q}
        defaultValue={values.q} placeholder="Job title, company or skill" />
    </label>
    <label>
      <MapPin size={19} aria-hidden="true" />
      <input type="text" name="location" aria-label="Location" title="Enter an exact location" maxLength={textLimits.location}
        defaultValue={values.location} placeholder="Exact location" />
    </label>
    <Button type="submit" size="lg">Find jobs</Button>
  </form>;
}
