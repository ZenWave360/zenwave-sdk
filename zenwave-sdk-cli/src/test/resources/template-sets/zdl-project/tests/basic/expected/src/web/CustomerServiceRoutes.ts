// customers -> CustomerService
router.post("/customers", createCustomer); // zdl: CustomerService.createCustomer
router.get("/customers/{id}", getCustomer); // zdl: CustomerService.getCustomer
