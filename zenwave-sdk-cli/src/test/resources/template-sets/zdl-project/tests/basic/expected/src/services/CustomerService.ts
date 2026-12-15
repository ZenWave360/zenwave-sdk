export interface CustomerService {
  createCustomer(input: CustomerInput): Promise<Customer>;
  getCustomer(id: string): Promise<Customer>;
}
