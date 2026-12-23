import { RouterProvider } from "react-router-dom";
import { AuthProvider } from "./app/AuthContext.jsx";
import { ErrorBoundary } from "./app/ErrorBoundary.jsx";
import { router } from "./app/router.jsx";

export function App() {
  return (
    <ErrorBoundary>
      <AuthProvider>
        <RouterProvider router={router} />
      </AuthProvider>
    </ErrorBoundary>
  );
}
