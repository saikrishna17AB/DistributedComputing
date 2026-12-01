import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
public class CalculatorServer{
    public static class Calculator extends UnicastRemoteObject implements CalculatorService{
        public Calculator() throws RemoteException{
            super();
        }

        public int add(int a,int b) throws RemoteException{
            System.out.println("Request received : "+a+"+"+b);
            return a+b;
        }

    }
    public static void main(String args[]){
        try{
            Calculator service =new Calculator();
            Registry registry=LocateRegistry.createRegistry(1099);
            registry.rebind("CalculatorService",service);
            System.out.println("Calculator is ready");
        }
        catch(Exception e){
            e.printStackTrace();
        }
    }
}