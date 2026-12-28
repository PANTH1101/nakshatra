import { StrictMode } from "react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import * as authApi from "./authApi.js";
import { VerifyEmailPage } from "./VerifyEmailPage.jsx";

describe("VerifyEmailPage", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("reads token query param, submits once under StrictMode, and shows success", async () => {
    const spy = vi.spyOn(authApi, "verifyEmailRequest").mockResolvedValueOnce({
      success: true,
      message: "Email verified successfully. You can now log in.",
    });

    render(
      <StrictMode>
        <MemoryRouter initialEntries={["/verify-email?token=valid-token-123"]}>
          <Routes>
            <Route path="/verify-email" element={<VerifyEmailPage />} />
          </Routes>
        </MemoryRouter>
      </StrictMode>
    );

    await waitFor(() => {
      expect(screen.getByText("Email verified")).toBeInTheDocument();
    });
    expect(spy).toHaveBeenCalledTimes(1);
    expect(spy).toHaveBeenCalledWith({ token: "valid-token-123" });
    expect(screen.queryByText(/valid-token-123/)).not.toBeInTheDocument();
  });

  it("displays backend error message for expired or invalid tokens", async () => {
    vi.spyOn(authApi, "verifyEmailRequest").mockRejectedValueOnce({
      response: {
        status: 400,
        data: { message: "Invalid or expired verification token" },
      },
    });

    render(
      <MemoryRouter initialEntries={["/verify-email?token=expired-token"]}>
        <Routes>
          <Route path="/verify-email" element={<VerifyEmailPage />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText("Verification failed")).toBeInTheDocument();
    });
    expect(screen.getByRole("alert")).toHaveTextContent("Invalid or expired verification token");
  });

  it("accepts an email code with leading zeroes only on explicit submit", async () => {
    const spy = vi.spyOn(authApi, "verifyEmailRequest").mockResolvedValueOnce({ success: true });

    render(
      <MemoryRouter initialEntries={["/verify-email"]}>
        <Routes>
          <Route path="/verify-email" element={<VerifyEmailPage />} />
        </Routes>
      </MemoryRouter>
    );

    expect(spy).not.toHaveBeenCalled();
    fireEvent.change(screen.getByRole("textbox", { name: "Email" }), { target: { value: "fixture@example.invalid" } });
    fireEvent.change(screen.getByRole("textbox", { name: "Verification code" }), { target: { value: "012345" } });
    fireEvent.click(screen.getByRole("button", { name: "Verify email" }));
    await screen.findByRole("heading", { name: "Email verified" });
    expect(spy).toHaveBeenCalledExactlyOnceWith({ email: "fixture@example.invalid", code: "012345" });
  });
});
