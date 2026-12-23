import { Link } from "react-router-dom";
import { Compass } from "lucide-react";
import { Button, Card, EmptyState } from "../components/index.js";

export function NotFoundPage() {
  return (
    <div className="nk-container" style={{ paddingBlock: "var(--space-12)" }}>
      <Card>
        <EmptyState
          icon={Compass}
          title="Page not found"
          description="The route you requested does not exist in Nakshatra."
          action={
            <Link to="/">
              <Button variant="primary">Return home</Button>
            </Link>
          }
        />
      </Card>
    </div>
  );
}
