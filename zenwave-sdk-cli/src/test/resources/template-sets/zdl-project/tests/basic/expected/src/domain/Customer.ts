export interface Customer {
  username: string;
  email: string;
  age?: number;
  created?: Date;
  status?: CustomerStatus;
}
