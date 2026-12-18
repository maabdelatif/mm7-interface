package com.abdelama.mm7;

/**
 * The MMSC's answer to a submit request.
 *
 * @param transactionId the {@code TransactionID} sent with the request
 * @param httpStatus    HTTP status code of the response
 * @param statusCode    MM7 status code (1000 = success; 2xxx client errors, 3xxx server errors, 4xxx service errors),
 *                      or {@code -1} if the response had none
 * @param statusText    MM7 status text, or the SOAP fault string
 * @param details       extra detail the MMSC gave, or {@code null}
 * @param messageId     the MMSC's {@code MessageID} for the accepted message, or {@code null}
 * @param responseXml   the SOAP envelope of the response, for logging
 */
public record SubmitResult(
        String transactionId,
        int httpStatus,
        int statusCode,
        String statusText,
        String details,
        String messageId,
        String responseXml) {

    /** Whether the MMSC accepted the message (an MM7 status code in the 1xxx range). */
    public boolean isSuccess() {
        return statusCode >= 1000 && statusCode < 2000;
    }
}
