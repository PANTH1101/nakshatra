import { createContext } from "react";

export const AUTH_STATUS = {
  INITIALIZING: "INITIALIZING",
  AUTHENTICATED: "AUTHENTICATED",
  UNAUTHENTICATED: "UNAUTHENTICATED",
  CHECK_FAILED: "CHECK_FAILED",
};

export const AuthContext = createContext(null);
