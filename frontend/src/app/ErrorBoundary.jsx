import { Component } from "react";
import { Alert, Button, Card } from "../components/index.js";

export class ErrorBoundary extends Component {
  constructor(props) {
    super(props);
    this.state = { hasError: false };
  }

  static getDerivedStateFromError() {
    return { hasError: true };
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="nk-container" style={{ paddingBlock: "var(--space-12)" }}>
          <Card
            title="Something went wrong"
            subtitle="An unexpected rendering error occurred."
          >
            <div className="nk-stack-sm">
              <Alert variant="danger">
                Please reload the page to recover your workspace.
              </Alert>
              <div>
                <Button onClick={() => window.location.reload()}>Reload page</Button>
              </div>
            </div>
          </Card>
        </div>
      );
    }

    return this.props.children;
  }
}
