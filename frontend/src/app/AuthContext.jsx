import { useCallback, useEffect, useRef, useState } from "react";
import { currentUserRequest, loginRequest, logoutRequest } from "../features/auth/authApi.js";
import { normalizeApiError } from "../services/errorNormalizer.js";
import { AUTH_STATUS, AuthContext } from "./authContextValue.js";

const guest = { status: AUTH_STATUS.UNAUTHENTICATED, user: null };

function authenticated(envelope) {
  const user = envelope?.data;
  if (!user?.userId || !user.role || !user.roles?.includes(user.role)) {
    throw new Error("Invalid session response");
  }
  return { status: AUTH_STATUS.AUTHENTICATED, user };
}

export function AuthProvider({ children }) {
  const [session, setSession] = useState({ status: AUTH_STATUS.INITIALIZING, user: null });
  const generation = useRef(0);
  const checking = useRef(null);
  const changing = useRef(null);
  const channel = useRef(null);

  const checkSession = useCallback(() => {
    if (changing.current || checking.current) return;
    const started = generation.current;
    const request = currentUserRequest();
    checking.current = request;
    request.then(authenticated).then((next) => {
      if (started === generation.current) setSession(next);
    }).catch((error) => {
      if (started !== generation.current) return;
      const sessionError = normalizeApiError(error);
      if (sessionError.status === 401) {
        setSession(guest);
      } else {
        setSession((prev) => prev.user ? prev : { status: AUTH_STATUS.CHECK_FAILED, user: null, sessionError });
      }
    }).finally(() => {
      if (checking.current === request) checking.current = null;
    });
  }, []);

  useEffect(() => {
    checkSession();
    window.addEventListener("nakshatra:check-session", checkSession);
    // A tab change or a restored page supersedes any read already in flight.
    const revalidate = () => {
      generation.current++;
      checking.current = null;
      if (changing.current) changing.current.then(checkSession, checkSession);
      else checkSession();
    };
    const restore = (event) => { if (event.persisted) revalidate(); };
    window.addEventListener("pageshow", restore);
    if (typeof BroadcastChannel === "function") {
      try {
        channel.current = new BroadcastChannel("nakshatra_session");
        channel.current.onmessage = revalidate;
      } catch {
        // Some browser privacy settings disable this optional notification channel.
        channel.current = null;
      }
    }
    return () => {
      channel.current?.close();
      channel.current = null;
      window.removeEventListener("pageshow", restore);
      window.removeEventListener("nakshatra:check-session", checkSession);
    };
  }, [checkSession]);

  // Only login and logout mutate the cookie. Ignore reads started before either operation.
  function changeSession(action) {
    generation.current++;
    checking.current = null;
    const run = () => navigator.locks?.request
      ? navigator.locks.request("nakshatra_session", action)
      : action();
    const pending = (changing.current ?? Promise.resolve()).then(run, run).finally(() => {
      if (changing.current === pending) changing.current = null;
    });
    changing.current = pending;
    return pending;
  }

  function login(credentials) {
    return changeSession(async () => {
      const next = authenticated(await loginRequest(credentials));
      setSession(next);
      channel.current?.postMessage("changed");
      return next.user;
    });
  }

  function logout() {
    return changeSession(async () => {
      try {
        await logoutRequest();
        channel.current?.postMessage("changed");
        return { serverRevoked: true, message: null };
      } catch {
        return { serverRevoked: false, message: "Server sign-out failed. Your session may still be active." };
      } finally {
        setSession(guest);
      }
    });
  }

  return (
    <AuthContext.Provider value={{
      ...session,
      isAuthenticated: session.status === AUTH_STATUS.AUTHENTICATED,
      login, logout, retrySession: checkSession,
    }}>
      {children}
    </AuthContext.Provider>
  );
}
