/**
 * Normalizes Axios / Spring Boot ApiResponse<T> errors into a predictable UI shape.
 */
export function normalizeApiError(error) {
  const response = error?.response;
  const status = response?.status ?? 0;
  const payload = response?.data;

  const fieldErrors = {};
  if (Array.isArray(payload?.errors)) {
    for (const item of payload.errors) {
      if (item?.field && item?.message && !fieldErrors[item.field]) {
        fieldErrors[item.field] = item.message;
      }
    }
  }

  const rawRetryAfter = response?.headers?.["retry-after"];
  const parsedRetryAfter = rawRetryAfter ? Number.parseInt(rawRetryAfter, 10) : null;
  const retryAfterSeconds =
    Number.isFinite(parsedRetryAfter) && parsedRetryAfter > 0 ? parsedRetryAfter : null;

  let message = payload?.message;
  if (!message) {
    if (status === 429) {
      message = retryAfterSeconds
        ? `Too many attempts. Please wait ${retryAfterSeconds} seconds and try again.`
        : "Too many attempts. Please wait a moment and try again.";
    } else if (status === 0) {
      message = "Unable to reach the server. Please check your connection and try again.";
    } else {
      message = "Something went wrong. Please try again.";
    }
  } else if (status === 429 && retryAfterSeconds && !message.includes(String(retryAfterSeconds))) {
    message = `${message} Try again in ${retryAfterSeconds} seconds.`;
  }

  return {
    status,
    message,
    fieldErrors,
    retryAfterSeconds,
  };
}
