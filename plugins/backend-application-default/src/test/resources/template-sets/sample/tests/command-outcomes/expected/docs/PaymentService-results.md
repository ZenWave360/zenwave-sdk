# PaymentService results

## capture
returns: Payment

## voidPayment
returns: Payment
- throws VoidFailedException (VoidFailedException) with VoidFailed, commits
- throws PaymentNotFoundException (PaymentNotFoundException)
commitOn: VoidFailedException

## cancel
returns: void
- throws NotCancellableException (NotCancellableException)

## count
returns: Long (primitive)

## getPayment
returns: Payment?
