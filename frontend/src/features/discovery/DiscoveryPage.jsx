import { useState } from "react";
import { ArrowUpRight, ChevronDown, ChevronLeft, ChevronRight, SlidersHorizontal, X } from "lucide-react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { Alert, Button, Input, Modal, Spinner } from "../../components/index.js";
import { choices, facets, parseSearch, queryString, sortOptions, textLimits } from "./discoveryApi.js";
import { useDiscovery } from "./useDiscovery.js";
import { SearchBar } from "./SearchBar.jsx";
import { ListingHeader } from "./ListingHeader.jsx";
import "./discovery.css";

function Filters({ values, apply }) {
  return <form className="discovery-facets" onSubmit={event => {
    event.preventDefault();
    apply(Object.fromEntries(new FormData(event.currentTarget)));
  }}>
    {["employmentType", "workplaceType"].map(key =>
      <label key={key} className="nk-field">
        <span className="nk-field__label">{key === "employmentType" ? "Employment type" : "Workplace type"}</span>
        <span className="job-choice">
          <select name={key} defaultValue={values[key] || ""} className="nk-field__input">
            <option value="">Any</option>
            {Object.entries(choices[key]).map(([value, label]) => <option value={value} key={value}>{label}</option>)}
          </select>
          <ChevronDown size={16} aria-hidden="true" />
        </span>
      </label>)}
    <Input name="skill" label="Required skill" maxLength={textLimits.skill} defaultValue={values.skill}
      placeholder="e.g. Java" hint="Use one exact skill name." />
    <Button type="submit">Apply filters</Button>
    <Button type="reset" variant="ghost" onClick={() => apply({ employmentType: "", workplaceType: "", skill: "" })}>Reset filters</Button>
  </form>;
}

function Paging({ data, url }) {
  const { page, totalPages } = data;
  if (totalPages <= 1) return null;
  const previous = <><ChevronLeft size={16} aria-hidden="true" /> Previous</>;
  const next = <>Next <ChevronRight size={16} aria-hidden="true" /></>;
  return <nav className="discovery-pages" aria-label="Results pages">
    {page ? <Link to={url(page - 1)}>{previous}</Link> : <button disabled>{previous}</button>}
    <span aria-current="page">Page {page + 1} of {totalPages}</span>
    {page + 1 < totalPages && page < 1000 ? <Link to={url(page + 1)}>{next}</Link> : <button disabled>{next}</button>}
    {page === 1000 && totalPages > 1001 && <p>Refine your search to see more results.</p>}
  </nav>;
}

function Results({ path, search, values }) {
  const { data, status: errorStatus, retry } = useDiscovery({ search });
  const pageUrl = page => path + queryString({ ...values, page });
  if (errorStatus != null) return <Alert variant="danger" title={errorStatus === 400 ? "Check your search" : "Couldn’t load jobs"}>
    <p>{errorStatus === 400 ? "Try a different search term or remove a filter." : "Check your connection and try again."}</p>
    <Button variant="secondary" onClick={retry}>Retry</Button>
  </Alert>;
  if (!data) return <div className="discovery-message" role="status"><Spinner label="Loading jobs" /> Searching for jobs…</div>;
  if (!data.items.length) {
    const filtered = facets.some(key => values[key]);
    const searched = values.q || values.location;
    return <div className="discovery-message" role="status">
      <h2>{values.page ? "This page is empty" : filtered ? "No jobs match your filters" : searched
        ? "No jobs match your search" : "No jobs available yet"}</h2>
      {values.page ? <Link to={pageUrl(0)}>Return to the first page</Link>
        : filtered || searched ? <Link to={path}>Browse all jobs</Link>
          : <p>Check back for new openings.</p>}
    </div>;
  }
  return <>
    <p className="result-count" role="status">
      {data.totalElements.toLocaleString()} {data.totalElements === 1 ? "job" : "jobs"} found
      {data.totalPages > 1 && <span> · Page {data.page + 1} of {data.totalPages}</span>}
    </p>
    <ul className="discovery-list" aria-label="Job results">
      {data.items.map(job => <li key={job.id}>
        <article>
          <ListingHeader job={job} summary>
            <h2><Link to={path + "/" + job.id + search}>{job.title}
              <span className="listing-action" aria-hidden="true">View job <ArrowUpRight size={16} /></span>
            </Link></h2>
          </ListingHeader>
        </article>
      </li>)}
    </ul>
    <Paging data={data} url={pageUrl} />
  </>;
}

export function DiscoveryPage() {
  const { pathname, search } = useLocation();
  const path = pathname.startsWith("/applicant/") ? "/applicant/jobs" : "/jobs";
  const { values, invalid } = parseSearch(search);
  const canonical = queryString(values);
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const active = ["q", "location", ...facets].filter(key => values[key]);

  function update(change) {
    setOpen(false);
    navigate(path + queryString({ ...values, ...change, page: 0 }));
  }
  return <div className={"discovery" + (path === "/jobs" ? " public-width" : "")}>
    <header className="discovery-hero">
      <h1>Find your next job</h1>
      <SearchBar key={canonical} path={path} values={values} />
    </header>
    {invalid.length > 0 && <Alert variant="warning">Some search parameters were invalid or unsupported.{" "}
      <Link to={path + canonical} replace>Use valid filters only</Link></Alert>}
    <div className="discovery-body">
      <aside className="discovery-sidebar" aria-label="Job filters">
        <h2><SlidersHorizontal size={19} aria-hidden="true" /> Filters</h2>
        <Filters key={canonical} values={values} apply={update} />
      </aside>
      <section className="discovery-results" aria-label="Search results">
        <div className="discovery-tools">
          <Button className="discovery-mobile" variant="secondary" aria-haspopup="dialog" onClick={() => setOpen(true)}>
            <SlidersHorizontal size={16} aria-hidden="true" />Filters
          </Button>
          <label>Sort by
            <span className="job-choice">
              <select value={values.sort} onChange={e => update({ sort: e.target.value })}>
                {Object.entries(sortOptions).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
              </select>
              <ChevronDown aria-hidden="true" size={16} />
            </span>
          </label>
        </div>
        {active.length > 0 && <div className="discovery-active" aria-label="Active search criteria" role="group">
          {active.map(key => {
            const label = choices[key]?.[values[key]] || values[key];
            const prefix = { q: "Search", skill: "Skill", location: "Location" }[key];
            const name = prefix ? prefix + ": " + label : label;
            return <button key={key} aria-label={"Remove " + name} onClick={() => update({ [key]: "" })}>
              {name} <X aria-hidden="true" size={14} />
            </button>;
          })}
          <Link to={path}>Clear all</Link>
        </div>}
        <Results key={canonical} path={path} search={canonical} values={values} />
      </section>
    </div>
    <Modal isOpen={open} title="Filters" onClose={() => setOpen(false)}>
      <Filters values={values} apply={update} />
    </Modal>
  </div>;
}
