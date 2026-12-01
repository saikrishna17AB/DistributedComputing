import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
public class CalculatorClient{
    public static void main(String[] args){
        try{
            String host=(args.length>0) ? args[0] : "localhost";
            Registry registry=LocateRegistry.getRegistry(host,1099);

            CalculatorService service=(CalculatorService) registry.lookup("CalculatorService");

            int result=service.add(40,50);
            System.out.println("Result received from server: "+result);
        }
        catch(Exception e){
            e.printStackTrace();
        }
    }
}