package com.example.ledgerclient.models.ledger;

/**
 * A request that got no answer in time.
 *
 * @param closeIfMissing refuses the request for good when the ledger does not have it. Only for pay and send
 */
public record RequestToConfirm(String transferId, LedgerRequest request, boolean closeIfMissing) {}
